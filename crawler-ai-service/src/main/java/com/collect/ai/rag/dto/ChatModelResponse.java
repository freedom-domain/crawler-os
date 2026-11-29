package com.collect.ai.rag.dto;

import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import lombok.Data;

@Data
public class ChatModelResponse {
    @JsonSerialize(using = ToStringSerializer.class)
    private Long id;
    private String name;
    @JsonSerialize(using = ToStringSerializer.class)
    private Long providerId;
    private String providerName;
    private String chatProvider;
    private String chatBaseUrl;
    private String chatModel;
    private int contextLength;
    private boolean apiKeyConfigured;
    private boolean defaultModel;
}
