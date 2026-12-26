package com.responsive.chatbot.poc.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.responsive.chatbot.poc.service.DocumentProcessingStatus;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/** Returns a retryable HTTP response until startup document processing is complete. */
@Component
public class DocumentReadinessFilter extends OncePerRequestFilter {
  private final DocumentProcessingStatus processing;
  private final ObjectMapper mapper;

  /**
   * Initializes the API readiness filter with the same progress snapshot used by status polling.
   */
  public DocumentReadinessFilter(DocumentProcessingStatus processing, ObjectMapper mapper) {
    this.processing = processing;
    this.mapper = mapper;
  }

  /** Keeps the status endpoint and non-application endpoints accessible. */
  @Override
  protected boolean shouldNotFilter(HttpServletRequest request) {
    String path = request.getRequestURI().substring(request.getContextPath().length());
    return !path.startsWith("/api/v1/") || path.equals("/api/v1/status");
  }

  /** Rejects early API requests before any chat graph, SSE worker or approval action is started. */
  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws ServletException, IOException {
    var snapshot = processing.snapshot();
    if (snapshot.ready()) {
      chain.doFilter(request, response);
      return;
    }
    response.setStatus(HttpServletResponse.SC_SERVICE_UNAVAILABLE);
    if (snapshot.status() == DocumentProcessingStatus.Status.PROCESSING) {
      response.setHeader(HttpHeaders.RETRY_AFTER, "15");
    }
    response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
    response.setContentType(MediaType.APPLICATION_JSON_VALUE);
    mapper.writeValue(response.getOutputStream(), snapshot);
  }
}
