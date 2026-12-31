package com.iemr.flw.utils;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.iemr.flw.dto.iemr.PaymentRequest;

/**
 * SSD (Utprerona) payment request for the logs: the same JSON that is sent, without the
 * documents of each item (incentiveDoc, base64 images), which are large and personal.
 */
public final class PaymentRequestLog {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private PaymentRequestLog() {
    }

    public static String withoutDocs(PaymentRequest request) {
        if (request == null) {
            return "null";
        }
        try {
            JsonNode root = MAPPER.valueToTree(request);
            JsonNode items = root.get("items");
            if (items != null && items.isArray()) {
                for (JsonNode item : items) {
                    if (item instanceof ObjectNode obj) {
                        obj.remove("incentiveDoc");
                        obj.remove("incentiveDocs");
                    }
                }
            }
            return MAPPER.writeValueAsString(root);
        } catch (RuntimeException | com.fasterxml.jackson.core.JsonProcessingException e) {
            return "submission_id=" + request.submissionId + " (could not print request: " + e.getMessage() + ")";
        }
    }
}
