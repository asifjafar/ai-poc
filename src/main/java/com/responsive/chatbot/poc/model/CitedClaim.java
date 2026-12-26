package com.responsive.chatbot.poc.model;

import java.io.Serializable;
import java.util.List;

/** A draft answer statement and its one-based evidence references. */
public record CitedClaim(String text, List<Integer> sources) implements Serializable {
  /** Copies evidence references so the verified draft cannot be modified in place. */
  public CitedClaim {
    sources = List.copyOf(sources);
  }
}
