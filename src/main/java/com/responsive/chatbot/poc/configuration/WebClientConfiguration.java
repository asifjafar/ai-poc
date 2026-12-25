package com.responsive.chatbot.poc.configuration;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.reactive.function.client.WebClient;

@Configuration
public class WebClientConfiguration {

  /** Creates the HTTP client for the external quote service. */
  @Bean
  public WebClient webClient() {
    return WebClient.builder().baseUrl("https://zenquotes.io").build();
  }
}
