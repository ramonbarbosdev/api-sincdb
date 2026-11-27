package com.api_sincdb.security;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

import org.springframework.http.MediaType;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.GenericFilterBean;

import com.api_sincdb.context.TenantContext;
import com.api_sincdb.context.TenantRuntimeContext;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

public class JwtApiAutenticacaoFilter extends GenericFilterBean {

    @Override
    public void doFilter(ServletRequest request, ServletResponse response, FilterChain chain)
            throws IOException, ServletException {

        JWTTokenAutenticacaoService jwtService = new JWTTokenAutenticacaoService();
        HttpServletRequest httpRequest = (HttpServletRequest) request;
        HttpServletResponse httpResponse = (HttpServletResponse) response;
        String token = jwtService.obterTokenHeaderOuCookie(httpRequest);
        boolean rotaPublica = rotaAcessivelSemAutenticacao(httpRequest);

        try {
            if (SecurityContextHolder.getContext().getAuthentication() == null) {
                boolean tentarAutenticar = !rotaPublica || jwtService.tokenComClaimsValidos(token);

                if (tentarAutenticar) {
                    Authentication authentication = jwtService.getAuthentication(httpRequest, httpResponse);

                    if (authentication != null) {
                        SecurityContextHolder.getContext().setAuthentication(authentication);
                    } else if (!rotaPublica && encerrarComTokenInvalido(token, httpResponse, jwtService)) {
                        return;
                    }
                }
            }

            preencherTenantRuntime(jwtService, httpRequest);

            if (!rotaPublica && tokenTemporarioEmRotaProtegida(httpRequest)) {
                escreverErroSelecaoOrganizacaoObrigatoria((HttpServletResponse) response);
                return;
            }

            chain.doFilter(request, response);
        } finally {
            TenantContext.clear();
            TenantRuntimeContext.clear();
        }
    }

    private void preencherTenantRuntime(JWTTokenAutenticacaoService jwtService, HttpServletRequest request) {
        String token = jwtService.obterTokenHeaderOuCookie(request);

        if (token == null || token.isBlank()) {
            return;
        }

        try {
            String idTenant = jwtService.extractTenantId(token);
            String idEmpresa = jwtService.extractEmpresaId(token);
            String idUsuario = jwtService.extractLogin(token);
            String login = jwtService.extractSubject(token);

            TenantContext.setTenantId(idTenant);
            TenantRuntimeContext.set(idUsuario, idEmpresa, idTenant, login);
        } catch (Exception ignored) {
            TenantContext.clear();
            TenantRuntimeContext.clear();
        }
    }

    private boolean tokenTemporarioEmRotaProtegida(HttpServletRequest request) {
        String idUsuario = TenantRuntimeContext.getIdUsuario();
        String idEmpresa = TenantRuntimeContext.getIdEmpresa();
        String idTenant = TenantRuntimeContext.getIdTenant();

        if (idUsuario == null || idUsuario.isBlank()) {
            return false;
        }

        if (idEmpresa != null && !idEmpresa.isBlank() && idTenant != null && !idTenant.isBlank()) {
            return false;
        }

        return !rotaPermitidaComTokenTemporario(request);
    }

    private boolean rotaPermitidaComTokenTemporario(HttpServletRequest request) {
        String path = request.getServletPath();
        String method = request.getMethod();

        if ("OPTIONS".equalsIgnoreCase(method)) {
            return true;
        }

        return "POST".equalsIgnoreCase(method) && "/auth/selecionar-organizacao".equals(path);
    }

    private boolean rotaAcessivelSemAutenticacao(HttpServletRequest request) {
        String path = request.getServletPath();
        String method = request.getMethod();

        if ("OPTIONS".equalsIgnoreCase(method)) {
            return true;
        }

        if ("GET".equalsIgnoreCase(method) && ("/status/".equals(path) || "/status".equals(path))) {
            return true;
        }

        if ("POST".equalsIgnoreCase(method) && ("/auth/login".equals(path)
                || "/auth/register".equals(path)
                || "/auth/logout".equals(path)
                || "/auth/selecionar-organizacao".equals(path))) {
            return true;
        }

        return path != null && path.startsWith("/sincdb-socket");
    }

    private void escreverErroSelecaoOrganizacaoObrigatoria(HttpServletResponse response) throws IOException {
        response.setStatus(HttpServletResponse.SC_FORBIDDEN);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE + ";charset=UTF-8");
        response.getWriter().write(
                "{\"message\":\"Selecione uma organizacao antes de acessar este recurso.\",\"status\":403}");
    }

    private boolean encerrarComTokenInvalido(
            String token,
            HttpServletResponse response,
            JWTTokenAutenticacaoService jwtService) throws IOException {
        if (token == null || token.isBlank()) {
            return false;
        }
        if (response.getStatus() == HttpServletResponse.SC_UNAUTHORIZED) {
            return true;
        }
        if (SecurityContextHolder.getContext().getAuthentication() != null) {
            return false;
        }
        if (!jwtService.tokenComClaimsValidos(token)) {
            jwtService.escreverRespostaNaoAutorizado(response, "{\"error\":\"Token invalido ou expirado.\"}");
            return true;
        }
        return false;
    }
}
