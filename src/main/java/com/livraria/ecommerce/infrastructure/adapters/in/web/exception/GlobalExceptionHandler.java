package com.livraria.ecommerce.infrastructure.adapters.in.web.exception;

import com.livraria.ecommerce.domain.exception.AuthenticationFailedException;
import com.livraria.ecommerce.domain.exception.BusinessException;
import com.livraria.ecommerce.domain.exception.EntityNotFoundException;
import com.livraria.ecommerce.domain.exception.ItemValidationException;
import com.livraria.ecommerce.domain.exception.TooManyRequestsException;
import com.livraria.ecommerce.infrastructure.adapters.in.web.filter.MdcLoggingFilter;
import com.livraria.ecommerce.infrastructure.security.BranchAccessDeniedException;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.TypeMismatchException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.validation.FieldError;
import org.springframework.web.ErrorResponse;
import org.springframework.web.HttpMediaTypeException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.ServletRequestBindingException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import org.springframework.web.servlet.resource.NoResourceFoundException;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @ExceptionHandler(EntityNotFoundException.class)
    public ResponseEntity<ApiErrorResponse> handleEntityNotFound(EntityNotFoundException ex, HttpServletRequest request) {
        log.warn("Entidade não encontrada: {}", ex.getMessage());
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(ApiErrorResponse.of(
                HttpStatus.NOT_FOUND.value(),
                "Not Found",
                ex.getMessage(),
                request.getRequestURI(),
                getCorrelationId()
        ));
    }

    @ExceptionHandler(AuthenticationFailedException.class)
    public ResponseEntity<ApiErrorResponse> handleAuthenticationFailed(AuthenticationFailedException ex, HttpServletRequest request) {
        log.warn("Falha de autenticação: {}", ex.getMessage());
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(ApiErrorResponse.of(
                HttpStatus.UNAUTHORIZED.value(),
                "Unauthorized",
                ex.getMessage(),
                request.getRequestURI(),
                getCorrelationId()
        ));
    }

    @ExceptionHandler(ItemValidationException.class)
    public ResponseEntity<ApiErrorResponse> handleItemValidation(ItemValidationException ex, HttpServletRequest request) {
        log.warn("Operação em lote recusada: {}", ex.getMessage());
        return ResponseEntity.status(HttpStatus.UNPROCESSABLE_ENTITY).body(ApiErrorResponse.ofValidation(
                HttpStatus.UNPROCESSABLE_ENTITY.value(),
                "Validation Failed",
                ex.getMessage(),
                request.getRequestURI(),
                getCorrelationId(),
                ex.getErrors()
        ));
    }

    @ExceptionHandler(BusinessException.class)
    public ResponseEntity<ApiErrorResponse> handleBusinessException(BusinessException ex, HttpServletRequest request) {
        log.warn("Regra de negócio violada: {}", ex.getMessage());
        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(ApiErrorResponse.of(
                HttpStatus.BAD_REQUEST.value(),
                "Bad Request",
                ex.getMessage(),
                request.getRequestURI(),
                getCorrelationId()
        ));
    }

    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<ApiErrorResponse> handleAccessDenied(AccessDeniedException ex, HttpServletRequest request) {
        log.warn("Acesso negado: {}", ex.getMessage());
        return ResponseEntity.status(HttpStatus.FORBIDDEN).body(ApiErrorResponse.of(
                HttpStatus.FORBIDDEN.value(),
                "Forbidden",
                ex instanceof BranchAccessDeniedException
                        ? ex.getMessage() : "Acesso negado para o recurso solicitado",
                request.getRequestURI(),
                getCorrelationId()
        ));
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ApiErrorResponse> handleValidation(MethodArgumentNotValidException ex, HttpServletRequest request) {
        Map<String, List<String>> errors = new HashMap<>();
        for (FieldError fieldError : ex.getBindingResult().getFieldErrors()) {
            errors.computeIfAbsent(fieldError.getField(), k -> new ArrayList<>())
                    .add(fieldError.getDefaultMessage());
        }

        return ResponseEntity.status(HttpStatus.UNPROCESSABLE_ENTITY).body(ApiErrorResponse.ofValidation(
                HttpStatus.UNPROCESSABLE_ENTITY.value(),
                "Validation Failed",
                "Erro de validação nos campos informados",
                request.getRequestURI(),
                getCorrelationId(),
                errors
        ));
    }

    /**
     * Erros de requisição do próprio Spring MVC (parâmetro/cabeçalho ausente, método não permitido, tipo de
     * mídia, corpo ilegível, tipo de parâmetro inválido, rota inexistente). São falhas do CLIENTE: devem
     * responder 4xx com mensagem clara, e não cair no handler genérico como 500.
     */
    @ExceptionHandler({
            ServletRequestBindingException.class,
            HttpRequestMethodNotSupportedException.class,
            HttpMediaTypeException.class,
            NoResourceFoundException.class,
            TypeMismatchException.class,
            HttpMessageNotReadableException.class
    })
    public ResponseEntity<ApiErrorResponse> handleBadRequest(Exception ex, HttpServletRequest request) {
        HttpStatusCode status = HttpStatus.BAD_REQUEST;
        HttpHeaders headers = new HttpHeaders();
        String message;
        if (ex instanceof ErrorResponse errorResponse) {
            status = errorResponse.getStatusCode();
            headers = errorResponse.getHeaders();
            message = errorResponse.getBody().getDetail();
        } else if (ex instanceof TypeMismatchException mismatch) {
            message = "Valor inválido para o parâmetro '" + mismatch.getPropertyName() + "'";
        } else {
            message = "Corpo da requisição ausente ou em formato inválido";
        }
        HttpStatus resolved = HttpStatus.resolve(status.value());
        return ResponseEntity.status(status).headers(headers).body(ApiErrorResponse.of(
                status.value(),
                resolved != null ? resolved.getReasonPhrase() : "Bad Request",
                message,
                request.getRequestURI(),
                getCorrelationId()
        ));
    }

    @ExceptionHandler(TooManyRequestsException.class)
    public ResponseEntity<ApiErrorResponse> handleTooManyRequests(TooManyRequestsException ex, HttpServletRequest request) {
        return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                .header(HttpHeaders.RETRY_AFTER, String.valueOf(ex.getRetryAfterSeconds()))
                .body(ApiErrorResponse.of(
                        HttpStatus.TOO_MANY_REQUESTS.value(),
                        "Too Many Requests",
                        ex.getMessage(),
                        request.getRequestURI(),
                        getCorrelationId()
                ));
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiErrorResponse> handleGeneralException(Exception ex, HttpServletRequest request) {
        log.error("Erro interno não tratado na aplicação: ", ex);
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(ApiErrorResponse.of(
                HttpStatus.INTERNAL_SERVER_ERROR.value(),
                "Internal Server Error",
                "Ocorreu um erro interno no servidor. Por favor, contate o suporte.",
                request.getRequestURI(),
                getCorrelationId()
        ));
    }

    private String getCorrelationId() {
        return MDC.get(MdcLoggingFilter.MDC_CORRELATION_ID);
    }
}

