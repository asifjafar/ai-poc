package com.responsive.chatbot.poc.model;

import java.util.Objects;

public class CustomerOrderModel {
  String orderId;
  String userId;
  String orderDetails;

  /** Creates a sample customer order with its identifier, user identifier and details. */
  public CustomerOrderModel(String orderId, String userId, String orderDetails) {
    this.orderId = orderId;
    this.userId = userId;
    this.orderDetails = orderDetails;
  }

  /** Returns the order identifier. */
  public String getOrderId() {
    return orderId;
  }

  /** Updates the order identifier. */
  public void setOrderId(String orderId) {
    this.orderId = orderId;
  }

  /** Returns the ordering user identifier. */
  public String getUserId() {
    return userId;
  }

  /** Updates the ordering user identifier. */
  public void setUserId(String userId) {
    this.userId = userId;
  }

  /** Returns the order details. */
  public String getOrderDetails() {
    return orderDetails;
  }

  /** Updates the order details. */
  public void setOrderDetails(String orderDetails) {
    this.orderDetails = orderDetails;
  }

  /** Compares orders using their identifiers, users and order details. */
  @Override
  public boolean equals(Object o) {
    if (this == o) return true;
    if (o == null || getClass() != o.getClass()) return false;
    CustomerOrderModel that = (CustomerOrderModel) o;
    return Objects.equals(orderId, that.orderId)
        && Objects.equals(userId, that.userId)
        && Objects.equals(orderDetails, that.orderDetails);
  }

  /** Returns a hash code derived from the order identifier, user identifier and details. */
  @Override
  public int hashCode() {
    return Objects.hash(orderId, userId, orderDetails);
  }
}
