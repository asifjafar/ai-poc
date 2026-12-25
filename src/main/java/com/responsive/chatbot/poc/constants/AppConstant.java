package com.responsive.chatbot.poc.constants;

import com.responsive.chatbot.poc.model.CustomerOrderModel;
import com.responsive.chatbot.poc.tools.*;
import java.util.*;

public final class AppConstant {
  public static final String LEAVE_POLICY_TEXT = "leave_policy.text";
  public static final String CLAUSE_PDF = "the_general_clauses_act,_1897.pdf";
  public static final String POLICY_COLLECTION = "leave_policy_semantic_v1";
  public static final String CLAUSE_COLLECTION = "legal_clauses_semantic_v1";
  public static final Set<String> ALLOWED_TOOLS =
      Set.of(
          LeavePolicyTool.TOOL_NAME,
          GeneralChatTool.TOOL_NAME,
          QuoteTool.TOOL_NAME,
          UserTool.TOOL_NAME,
          OrderDetailsTool.TOOL_NAME,
          LegalDefinitionTool.TOOL_NAME);

  /** Returns the sample orders used by the order lookup tool. */
  public static List<CustomerOrderModel> generateDummyOrders() {
    return List.of(
        new CustomerOrderModel("ORD1001", "U001", "MacBook Air M2, Qty: 1, ₹99,000"),
        new CustomerOrderModel("ORD1002", "U002", "Kindle Paperwhite, Qty: 2, ₹24,000"),
        new CustomerOrderModel("ORD1003", "U003", "Logitech MX Master 3S Mouse, Qty: 1, ₹8,500"),
        new CustomerOrderModel("ORD1004", "U004", "Sony WH-1000XM5 Headphones, Qty: 1, ₹29,990"),
        new CustomerOrderModel("ORD1005", "U005", "IKEA Study Lamp, Qty: 3, ₹4,500"),
        new CustomerOrderModel("ORD1006", "U006", "Samsung Galaxy S23, Qty: 1, ₹74,999"),
        new CustomerOrderModel("ORD1007", "U007", "Dell XPS 13, Qty: 1, ₹1,19,000"),
        new CustomerOrderModel("ORD1008", "U008", "Apple Watch SE, Qty: 2, ₹55,000"),
        new CustomerOrderModel("ORD1009", "U009", "Mi Standing Fan, Qty: 1, ₹3,299"),
        new CustomerOrderModel("ORD1010", "U010", "TP-Link WiFi Router AX3000, Qty: 1, ₹4,999"),
        new CustomerOrderModel("ORD1011", "U011", "Google Nest Mini, Qty: 1, ₹3,499"),
        new CustomerOrderModel("ORD1012", "U012", "Fire TV Stick 4K, Qty: 1, ₹5,999"),
        new CustomerOrderModel("ORD1013", "U013", "Philips Air Fryer, Qty: 1, ₹9,499"),
        new CustomerOrderModel("ORD1014", "U014", "Bose SoundLink Revolve, Qty: 1, ₹19,990"),
        new CustomerOrderModel("ORD1015", "U015", "Canon EOS M50 Mark II, Qty: 1, ₹59,999"),
        new CustomerOrderModel("ORD1016", "U016", "Lenovo Legion 5 Pro, Qty: 1, ₹1,44,000"),
        new CustomerOrderModel("ORD1017", "U017", "ASUS ROG Gaming Monitor, Qty: 1, ₹29,000"),
        new CustomerOrderModel("ORD1018", "U018", "Anker Power Bank 20,000mAh, Qty: 2, ₹6,000"),
        new CustomerOrderModel("ORD1019", "U019", "JBL Flip 6 Speaker, Qty: 1, ₹10,000"),
        new CustomerOrderModel("ORD1020", "U020", "Amazon Echo Show 8, Qty: 1, ₹11,499"),
        new CustomerOrderModel(
            "ORD1021", "U021", "Noise ColorFit Pro 4 Smartwatch, Qty: 1, ₹2,999"),
        new CustomerOrderModel("ORD1022", "U022", "Samsung T7 SSD 1TB, Qty: 1, ₹9,999"),
        new CustomerOrderModel("ORD1023", "U023", "HP Ink Tank Printer, Qty: 1, ₹11,000"),
        new CustomerOrderModel("ORD1024", "U024", "Boat Rockerz 255 Neckband, Qty: 3, ₹3,600"),
        new CustomerOrderModel("ORD1025", "U025", "Sony PS5 DualSense Controller, Qty: 1, ₹6,000"));
  }

  /** Returns the sample mapping from customer names to user identifiers. */
  public static Map<String, String> generateUserMap() {
    Map<String, String> userMap = new HashMap<>();
    userMap.put("Alice", "U001");
    userMap.put("Bob", "U002");
    userMap.put("Charlie", "U003");
    userMap.put("Diana", "U004");
    userMap.put("Eve", "U005");
    userMap.put("Frank", "U006");
    userMap.put("Grace", "U007");
    userMap.put("Hank", "U008");
    userMap.put("Ivy", "U009");
    userMap.put("Jack", "U010");
    userMap.put("Kara", "U011");
    userMap.put("Leo", "U012");
    userMap.put("Mia", "U013");
    userMap.put("Nate", "U014");
    userMap.put("Olivia", "U015");
    userMap.put("Paul", "U016");
    userMap.put("Quinn", "U017");
    userMap.put("Rachel", "U018");
    userMap.put("Steve", "U019");
    userMap.put("Tina", "U020");
    userMap.put("Uma", "U021");
    userMap.put("Victor", "U022");
    userMap.put("Wendy", "U023");
    userMap.put("Xander", "U024");
    userMap.put("Yara", "U025");
    return userMap;
  }
}
