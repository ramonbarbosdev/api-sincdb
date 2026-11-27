package com.api_sincdb.config;


import java.time.LocalDateTime;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.orm.jpa.JpaSystemException;
import org.springframework.transaction.TransactionSystemException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.server.ResponseStatusException;

import com.api_sincdb.domain.sistema.model.ErrorResponse;
import com.api_sincdb.excecoes.MensagemException;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonMappingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import jakarta.persistence.EntityNotFoundException;
import io.jsonwebtoken.ExpiredJwtException;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.MalformedJwtException;

@RestControllerAdvice
public class GlobalExceptionHandler {

    private ResponseEntity<ErrorResponse> respostaJson(ErrorResponse error, HttpStatus status) {
        return ResponseEntity.status(status)
                .contentType(MediaType.APPLICATION_JSON)
                .body(error);
    }

    private Throwable causaRaiz(Throwable ex) {
        Throwable atual = ex;
        while (atual.getCause() != null && atual.getCause() != atual) {
            atual = atual.getCause();
        }
        return atual;
    }

    @ExceptionHandler(ExpiredJwtException.class)
    public ResponseEntity<ErrorResponse> handleExpiredJwt(ExpiredJwtException ex) {
        ErrorResponse error = new ErrorResponse(
                "Token expirado. Faca login novamente.",
                HttpStatus.UNAUTHORIZED.value(),
                LocalDateTime.now());
        return respostaJson(error, HttpStatus.UNAUTHORIZED);
    }

    @ExceptionHandler(MalformedJwtException.class)
    public ResponseEntity<ErrorResponse> handleMalformedJwt(MalformedJwtException ex) {
        ErrorResponse error = new ErrorResponse(
                "Token malformado.",
                HttpStatus.UNAUTHORIZED.value(),
                LocalDateTime.now());
        return respostaJson(error, HttpStatus.UNAUTHORIZED);
    }

    @ExceptionHandler(JwtException.class)
    public ResponseEntity<ErrorResponse> handleJwt(JwtException ex) {
        ErrorResponse error = new ErrorResponse(
                "Token invalido.",
                HttpStatus.UNAUTHORIZED.value(),
                LocalDateTime.now());
        return respostaJson(error, HttpStatus.UNAUTHORIZED);
    }

    @ExceptionHandler(DataIntegrityViolationException.class)
    public ResponseEntity<?> handleDataIntegrityViolation(DataIntegrityViolationException ex) {
        
        
        String mensagemTratada = traduzMensagemViolacao(ex.getMessage());
        ErrorResponse error = new ErrorResponse(
                mensagemTratada,
                HttpStatus.CONFLICT.value(),
                LocalDateTime.now());

        return ResponseEntity.status(HttpStatus.CONFLICT).body(error);

    }

     private String traduzMensagemViolacao(String mensagemOriginal) {
        if (mensagemOriginal == null) return "Violação de integridade de dados.";
        Pattern pattern = Pattern.compile("violates foreign key constraint \"(.*?)\".*table \"(.*?)\"");
        Matcher matcher = pattern.matcher(mensagemOriginal);
        if (matcher.find()) {
            String constraint = matcher.group(1);
            String tabela = matcher.group(2);
            return String.format("A exclusão falhou: o registro está sendo utilizado na tabela '%s'.",
                    tabela, constraint);
        }
        return mensagemOriginal;
    }

    @ExceptionHandler(TransactionSystemException.class)
    public ResponseEntity<?> handleDataIntegrityViolation(TransactionSystemException ex) {
        Throwable rootCause = ex.getRootCause(); // aqui está o erro de verdade

        String detalhes = rootCause != null ? rootCause.getMessage() : "Erro desconhecido na transação JPA";

        ErrorResponse error = new ErrorResponse(
                detalhes,
                HttpStatus.BAD_REQUEST.value(),
                LocalDateTime.now());

        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(error);

    }

    @ExceptionHandler(MensagemException.class)
    public ResponseEntity<ErrorResponse> handleMensagemException(MensagemException ex) {
        HttpStatus status = ex.getHttpStatus();
        ErrorResponse error = new ErrorResponse(
                ex.getMessage(),
                status.value(),
                LocalDateTime.now());
        return ResponseEntity.status(status).body(error);
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<ErrorResponse> handleIllegalArgument(IllegalArgumentException ex) {
        ErrorResponse error = new ErrorResponse(
                ex.getMessage(),
                HttpStatus.BAD_REQUEST.value(),
                LocalDateTime.now());
        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(error);
    }

    @ExceptionHandler(IllegalStateException.class)
    public ResponseEntity<ErrorResponse> handleIllegalStateException(IllegalStateException ex) {
        ErrorResponse error = new ErrorResponse(
                ex.getMessage(),
                HttpStatus.NOT_FOUND.value(),
                LocalDateTime.now());
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(error);
    }

    @ExceptionHandler(EntityNotFoundException.class)
    public ResponseEntity<ErrorResponse> handleNotFound(EntityNotFoundException ex) {
        ErrorResponse error = new ErrorResponse(
                ex.getMessage(),
                HttpStatus.NOT_FOUND.value(),
                LocalDateTime.now());
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(error);
    }

    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<ErrorResponse> handleResponseStatusException(ResponseStatusException ex) {
        HttpStatus status = HttpStatus.valueOf(ex.getStatusCode().value());
        ErrorResponse error = new ErrorResponse(
                ex.getReason(),
                status.value(),
                LocalDateTime.now());
        return ResponseEntity.status(status).body(error);
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ErrorResponse> handleValidation(MethodArgumentNotValidException ex) {
        String message = ex.getBindingResult().getFieldErrors().stream()
                .findFirst()
                .map(error -> error.getDefaultMessage())
                .orElse("Requisicao invalida.");

        ErrorResponse error = new ErrorResponse(
                message,
                HttpStatus.BAD_REQUEST.value(),
                LocalDateTime.now());
        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(error);
    }

    // Handler genérico opcional
    @ExceptionHandler(Exception.class)
    public ResponseEntity<ErrorResponse> handleGeneric(Exception ex) {
        Throwable raiz = causaRaiz(ex);
        if (raiz instanceof ExpiredJwtException) {
            return handleExpiredJwt((ExpiredJwtException) raiz);
        }
        if (raiz instanceof MalformedJwtException) {
            return handleMalformedJwt((MalformedJwtException) raiz);
        }
        if (raiz instanceof JwtException) {
            return handleJwt((JwtException) raiz);
        }
        String mensagem = raiz.getMessage();
        if (mensagem != null) {
            String texto = mensagem.toLowerCase();
            if (texto.contains("does not exist") && (texto.contains("database") || texto.contains("role"))) {
                String amigavel = MensagemException.traduzirErroConexaoPostgreSql(ex, null, "local");
                ErrorResponse error = new ErrorResponse(
                        amigavel,
                        HttpStatus.NOT_FOUND.value(),
                        LocalDateTime.now());
                return respostaJson(error, HttpStatus.NOT_FOUND);
            }
        }
        ErrorResponse error = new ErrorResponse(
                ex.getMessage(),
                HttpStatus.INTERNAL_SERVER_ERROR.value(),
                LocalDateTime.now());
        return respostaJson(error, HttpStatus.INTERNAL_SERVER_ERROR);
    }
}
