package com.example.aikb.config;

import com.example.aikb.rag.HttpOcrClient;
import com.example.aikb.rag.OcrClient;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class OcrConfig {

    @Bean
    public OcrClient ocrClient(AiProperties properties, ObjectMapper objectMapper) {
        return new HttpOcrClient(properties.getOcr(), objectMapper);
    }
}
