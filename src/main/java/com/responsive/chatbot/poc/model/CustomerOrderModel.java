package com.responsive.chatbot.poc.model;

import java.util.Objects;

public class CustomerOrderModel {
  String orderId;
  String userId;
  String orderDetails;

  public CustomerOrderModel(String orderId, String userId, String orderDetails) {
    this.orderId = orderId;
    this.userId = userId;
    this.orderDetails = orderDetails;
  }

  public String getOrderId() {
    return orderId;
  }

  public void setOrderId(String orderId) {
    this.orderId = orderId;
  }

  public String getUserId() {
    return userId;
  }

  public void setUserId(String userId) {
    this.userId = userId;
  }

  public String getOrderDetails() {
    return orderDetails;
  }

  public void setOrderDetails(String orderDetails) {
    this.orderDetails = orderDetails;
  }

  @Override
  public boolean equals(Object o) {
    if (this == o) return true;
    if (o == null || getClass() != o.getClass()) return false;
    CustomerOrderModel that = (CustomerOrderModel) o;
    return Objects.equals(orderId, that.orderId)
        && Objects.equals(userId, that.userId)
        && Objects.equals(orderDetails, that.orderDetails);
  }

  @Override
  public int hashCode() {
    return Objects.hash(orderId, userId, orderDetails);
  }
}
