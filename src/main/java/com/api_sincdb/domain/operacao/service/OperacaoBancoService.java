package com.api_sincdb.domain.operacao.service;

import java.io.IOException;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import com.api_sincdb.domain.operacao.model.TerminalLog;
import com.api_sincdb.domain.parametro.service.ParametroMasterService;
import com.api_sincdb.util.SyncErrorFormatter;
import com.api_sincdb.websocket.LogPublisher;

@Service
public class OperacaoBancoService {

    @Autowired
    private ProcessoService processoService;

    @Autowired
    private LogPublisher logPublisher;

    @Autowired
    private ParametroMasterService parametroService;

    @Autowired
    private ColunaBackfillService colunaBackfillService;

    private String ultimaEtapaErro;
    private String ultimoObjetoErro;

    private static final List<String> ORDEM_GRUPOS_ESTRUTURA = List.of(
            "Schemas",
            "Extensões",
            "Enums",
            "Funções",
            "Criação de Tabelas",
            "DropViewsDependentes",
            "Alterações",
            "Preenchimento de Colunas",
            "Chaves Estrangeiras",
            "CreateViewsDependentes",
            "Views");

    private boolean grupoEhCritico(String tipo) {
        return switch (tipo) {
            case "Schemas",
                    "Criação de Tabelas",
                    "Alterações",
                    "Preenchimento de Colunas",
                    "Chaves Estrangeiras",
                    "Criacao",
                    "Atualizacao" ->
                true;
            default -> false;
        };
    }

    public void executarSincronizacaoEstrutura(
            Connection conexaoLocal,
            Connection conexaoCloud,
            HashMap<String, List<String>> queries,
            List<Map<String, String>> detalhes) throws IOException, SQLException {

        try {
            limparContextoErro();
            logPublisher.enviarLog(TerminalLog.warn("Iniciando sincronização"));

            int totalQueries = queries.values().stream().mapToInt(List::size).sum();
            AtomicInteger queriesExecutadas = new AtomicInteger(0);

            Map<String, Object> parametros = parametroService.carregarParametros();
            Boolean param = (Boolean) parametros.getOrDefault("PARAM_TOLERAR_ERROS_NAO_CRITICOS", false);
            boolean tolerarErrosNaoCriticos = Boolean.TRUE.equals(param);

            conexaoLocal.setAutoCommit(false);

            for (String tipo : ORDEM_GRUPOS_ESTRUTURA) {
                List<String> listaQueries = queries.get(tipo);
                if (listaQueries == null || listaQueries.isEmpty()) {
                    continue;
                }

                boolean continuarEmErro = tolerarErrosNaoCriticos && !grupoEhCritico(tipo);

                if ("Preenchimento de Colunas".equals(tipo)) {
                    colunaBackfillService.preencherColunasEApplicarNotNull(
                            conexaoCloud,
                            conexaoLocal,
                            listaQueries,
                            detalhes,
                            totalQueries,
                            queriesExecutadas);
                    continue;
                }

                executarGrupoDeQueries(
                        conexaoLocal,
                        tipo,
                        listaQueries,
                        detalhes,
                        totalQueries,
                        queriesExecutadas,
                        continuarEmErro);

                if (!"Alterações".equals(tipo)) {
                    conexaoLocal.commit();
                }
            }

            logPublisher.enviarLog(TerminalLog.done("Sincronização concluída com sucesso"));
            processoService.enviarProgresso("Concluido", 100, "Sincronização concluída com sucesso", null);

        } catch (SQLException e) {
            handleTransactionFailure(conexaoLocal, e);
        } finally {
            try {
                conexaoLocal.setAutoCommit(true);
            } catch (SQLException e) {
                logPublisher.enviarLog(TerminalLog.error("Erro ao reativar autoCommit: " + e.getMessage()));
            }
        }
    }

    public void executarQueriesEmLotes(Connection conexao, HashMap<String, List<String>> queries,
            List<Map<String, String>> detalhes) throws IOException, SQLException {
        try {
            limparContextoErro();
            logPublisher.enviarLog(TerminalLog.warn("Iniciando sincronização"));


            int totalQueries = queries.values().stream().mapToInt(List::size).sum();
            AtomicInteger queriesExecutadas = new AtomicInteger(0);

            Map<String, Object> parametros = parametroService.carregarParametros();
            Boolean param = (Boolean) parametros.getOrDefault("PARAM_TOLERAR_ERROS_NAO_CRITICOS", false);
            boolean tolerarErrosNaoCriticos = Boolean.TRUE.equals(param);

            conexao.setAutoCommit(false);

            for (Map.Entry<String, List<String>> grupo : queries.entrySet()) {
                String tipo = grupo.getKey();
                List<String> listaQueries = grupo.getValue();

                boolean continuarEmErro = tolerarErrosNaoCriticos && !grupoEhCritico(tipo);

                executarGrupoDeQueries(
                        conexao,
                        tipo,
                        listaQueries,
                        detalhes,
                        totalQueries,
                        queriesExecutadas,
                        continuarEmErro);

                if (!"Alterações".equals(tipo)) {
                    conexao.commit();
                }

            }

            logPublisher.enviarLog(TerminalLog.done("Sincronização concluída com sucesso"));
            processoService.enviarProgresso("Concluido", 100, "Sincronização concluída com sucesso", null);

        } catch (SQLException e) {
            handleTransactionFailure(conexao, e);
        } finally {
            try {
                conexao.setAutoCommit(true);
            } catch (SQLException e) {
                logPublisher.enviarLog(TerminalLog.error("Erro ao reativar autoCommit: " + e.getMessage()));

            }
        }
    }

    private void executarGrupoDeQueries(
            Connection conexao,
            String tipo,
            List<String> queries,
            List<Map<String, String>> detalhes,
            int totalQueries,
            AtomicInteger queriesExecutadas,
            boolean continuarEmErro) throws SQLException, IOException {

        if (queries == null || queries.isEmpty())
            return;

        logPublisher.enviarLog(TerminalLog.info("Executando " + tipo));

        boolean commitPorStatement = "Alterações".equals(tipo);

        if ("Views".equals(tipo)) {
            executarViewsComRetry(conexao, queries, detalhes, totalQueries, queriesExecutadas, continuarEmErro);
            return;
        }

        AtomicInteger ultimoProgressoEnviado = new AtomicInteger(-1);

        for (String query : queries) {

            String trimmed = query.trim();
            if (trimmed.isEmpty() || trimmed.startsWith("--")) {
                continue;
            }

            String tabela = extrairNomeTabelaDaQuery(query);

            int progressoAtual = (int) ((queriesExecutadas.incrementAndGet() / (double) totalQueries) * 100);

            // ENVIA WEBSOCKET APENAS SE O PERCENTUAL MUDAR
            if (progressoAtual != ultimoProgressoEnviado.get()) {
                processoService.enviarProgresso("Processando", progressoAtual,
                        "Processando " + tipo + ": " + tabela, tabela);
                ultimoProgressoEnviado.set(progressoAtual);
            }

            // Envia log somente a cada 200 registros
            if (queriesExecutadas.get() % 200 == 0) {
                logPublisher.enviarLog(TerminalLog.info("Processando " + tipo + ": " + tabela));
            }

            try (java.sql.Statement stmt = conexao.createStatement()) {
                stmt.execute(query);
                if (commitPorStatement) {
                    conexao.commit();
                }
            } catch (SQLException e) {
                registrarErroQuery(tipo, tabela, query, e, detalhes);

                if (commitPorStatement) {
                    try {
                        conexao.rollback();
                    } catch (SQLException rollbackEx) {
                        logPublisher.enviarLog(TerminalLog.error(
                                "Erro ao rollback após falha em alteração: " + rollbackEx.getMessage()));
                    }
                    continue;
                }

                if (!continuarEmErro) {
                    throw e;
                }

                continue;
            }
        }
    }

    /**
     * Recria views com retry: CREATE que falha por dependência ausente (42P01)
     * é reenfileirado até a dependência existir ou não haver mais progresso.
     */
    private void executarViewsComRetry(
            Connection conexao,
            List<String> queries,
            List<Map<String, String>> detalhes,
            int totalQueries,
            AtomicInteger queriesExecutadas,
            boolean continuarEmErro) throws SQLException, IOException {

        List<String> pendentes = new ArrayList<>(queries);
        List<String> adiadas = new ArrayList<>();
        int semProgresso = 0;

        while (!pendentes.isEmpty()) {
            adiadas.clear();
            int criadasNestaPassagem = 0;

            for (String query : pendentes) {
                String tabela = extrairNomeTabelaDaQuery(query);
                int progressoAtual = (int) ((queriesExecutadas.incrementAndGet() / (double) totalQueries) * 100);
                processoService.enviarProgresso("Processando", progressoAtual,
                        "Processando Views: " + tabela, tabela);

                try (java.sql.Statement stmt = conexao.createStatement()) {
                    stmt.execute(query);
                    if (query.trim().toUpperCase().startsWith("CREATE")) {
                        criadasNestaPassagem++;
                    }
                } catch (SQLException e) {
                    boolean dependenciaAusente = "42P01".equals(e.getSQLState())
                            && query.trim().toUpperCase().startsWith("CREATE");

                    if (dependenciaAusente) {
                        adiadas.add(query);
                        continue;
                    }

                    registrarErroQuery("Views", tabela, query, e, detalhes);

                    if (!continuarEmErro) {
                        throw e;
                    }
                }
            }

            if (adiadas.isEmpty()) {
                break;
            }

            if (criadasNestaPassagem == 0) {
                semProgresso++;
            } else {
                semProgresso = 0;
            }

            // Sem progresso em 2 passagens: dependência realmente inexistente
            if (semProgresso >= 2) {
                for (String query : adiadas) {
                    String tabelaView = extrairNomeTabelaDaQuery(query);
                    String resumo = SyncErrorFormatter.formatarErroGenerico(
                            "Views",
                            tabelaView,
                            "Dependência ausente após retentativas",
                            "42P01");
                    ultimaEtapaErro = "Views";
                    ultimoObjetoErro = tabelaView;
                    logPublisher.enviarLog(TerminalLog.error(resumo));
                    String trecho = SyncErrorFormatter.truncarSqlParaLog(query, 400);
                    if (!trecho.isEmpty()) {
                        logPublisher.enviarLog(TerminalLog.info("Script: " + trecho));
                    }

                    Map<String, String> criarDetalhe = new LinkedHashMap<>();
                    criarDetalhe.put("tabela", tabelaView);
                    criarDetalhe.put("acao", "Views");
                    criarDetalhe.put("erro", resumo);
                    detalhes.add(criarDetalhe);

                    if (!continuarEmErro) {
                        throw new SQLException(
                                "ERROR: relation dependency does not exist after retries",
                                "42P01");
                    }
                }
                break;
            }

            pendentes = new ArrayList<>(adiadas);
            logPublisher.enviarLog(TerminalLog.warn(
                    "Reordenando " + pendentes.size() + " views por dependência..."));
        }
    }

    public String extrairNomeTabelaDaQuery(String query) {
        query = query.trim().toUpperCase();

        String patternCreate = "CREATE TABLE IF NOT EXISTS ([\\w\\.]+)";
        String patternCreateSimple = "CREATE TABLE ([\\w\\.]+)";
        String patternAlter = "ALTER TABLE ([\\w\\.]+)";
        String patternForeign = "ALTER TABLE ONLY ([\\w\\.]+)";
        String patternInsert = "INSERT INTO ([\\w\\.]+)";

        List<String> patterns = Arrays.asList(patternCreate, patternCreateSimple, patternAlter, patternForeign,
                patternInsert);

        for (String patternStr : patterns) {
            Pattern pattern = Pattern.compile(patternStr);
            Matcher matcher = pattern.matcher(query);
            if (matcher.find()) {
                return matcher.group(1);
            }
        }

        return "desconhecida";
    }

    private void handleTransactionFailure(Connection conexao, SQLException e) throws SQLException {
        String resumo = SyncErrorFormatter.formatarFalhaTransacao(e, ultimaEtapaErro, ultimoObjetoErro);
        logPublisher.enviarLog(TerminalLog.error(resumo));

        try {
            conexao.rollback();
        } catch (SQLException ex) {
            logPublisher.enviarLog(TerminalLog.error("Erro ao tentar rollback: " + ex.getMessage()));
        }

        processoService.enviarProgresso("Erro", 0, resumo, ultimoObjetoErro);
        throw e;
    }

    private void limparContextoErro() {
        ultimaEtapaErro = null;
        ultimoObjetoErro = null;
    }

    private void registrarErroQuery(
            String etapa,
            String tabela,
            String query,
            SQLException e,
            List<Map<String, String>> detalhes) throws IOException {

        String resumo = SyncErrorFormatter.formatarErroSql(etapa, tabela, e);
        ultimaEtapaErro = etapa;
        ultimoObjetoErro = tabela;

        logPublisher.enviarLog(TerminalLog.error(resumo));
        String trecho = SyncErrorFormatter.truncarSqlParaLog(query, 400);
        if (!trecho.isEmpty()) {
            logPublisher.enviarLog(TerminalLog.info("Script: " + trecho));
        }

        Map<String, String> criarDetalhe = new LinkedHashMap<>();
        criarDetalhe.put("tabela", tabela);
        criarDetalhe.put("acao", etapa);
        criarDetalhe.put("erro", resumo);
        detalhes.add(criarDetalhe);
    }

}
