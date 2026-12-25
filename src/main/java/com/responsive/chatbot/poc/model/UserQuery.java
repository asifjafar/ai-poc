package com.responsive.chatbot.poc.model;

import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Getter
@Setter
@AllArgsConstructor
@NoArgsConstructor
public class UserQuery {
  /** The question submitted to the chat endpoint. */
  public String query;
}
