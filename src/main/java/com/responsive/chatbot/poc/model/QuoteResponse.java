package com.responsive.chatbot.poc.model;

public class QuoteResponse {
  private String q; // Quote text
  private String a; // Author

  /** Returns the quote text. */
  public String getQ() {
    return q;
  }

  /** Sets the quote text from the response. */
  public void setQ(String q) {
    this.q = q;
  }

  /** Returns the quote attribution. */
  public String getA() {
    return a;
  }

  /** Sets the quote attribution from the response. */
  public void setA(String a) {
    this.a = a;
  }
}
