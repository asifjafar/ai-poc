package com.responsive.chatbot.poc.model;

/** A decision for the exact checkpoint presented to the reviewer. */
public record ApprovalRequest(String checkpointId, Boolean approved) {}
