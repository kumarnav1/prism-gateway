package com.prism.gateway.error;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

/** Maps exceptions from admin / portal / health endpoints to the OpenAI error shape. */
@RestControllerAdvice
public class GlobalExceptionHandler {
  private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

  @ExceptionHandler(PrismException.class)
  public ResponseEntity<String> prism(PrismException e) {
    HttpHeaders headers = new HttpHeaders();
    e.headers().forEach(headers::add);
    return body(e.httpStatus(), e.type(), e.getMessage(), headers);
  }

  @ExceptionHandler({HttpMessageNotReadableException.class, MissingServletRequestParameterException.class,
      MethodArgumentTypeMismatchException.class, IllegalArgumentException.class})
  public ResponseEntity<String> badRequest(Exception e) {
    return body(400, "invalid_request_error", "Invalid request: " + rootMessage(e), new HttpHeaders());
  }

  @ExceptionHandler(NoResourceFoundException.class)
  public ResponseEntity<String> notFound(NoResourceFoundException e) {
    return body(404, "not_found_error", "No such endpoint: /" + e.getResourcePath(), new HttpHeaders());
  }

  @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
  public ResponseEntity<String> method(HttpRequestMethodNotSupportedException e) {
    return body(405, "invalid_request_error", e.getMessage(), new HttpHeaders());
  }

  @ExceptionHandler(Exception.class)
  public ResponseEntity<String> unexpected(Exception e) {
    log.error("Unhandled error", e);
    return body(500, "internal_error", "Internal gateway error", new HttpHeaders());
  }

  private static ResponseEntity<String> body(int status, String type, String message, HttpHeaders headers) {
    headers.setContentType(MediaType.APPLICATION_JSON);
    return new ResponseEntity<>(ErrorBodies.of(type, message).toString(), headers, HttpStatus.valueOf(status));
  }

  private static String rootMessage(Throwable e) {
    Throwable t = e;
    while (t.getCause() != null && t.getCause() != t) {
      t = t.getCause();
    }
    String m = t.getMessage();
    return m == null ? t.getClass().getSimpleName() : (m.length() > 200 ? m.substring(0, 200) : m);
  }
}
