package com.example.aikb;

import com.example.aikb.config.AiProperties;
import com.example.aikb.config.AuthProperties;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
@EnableConfigurationProperties({AiProperties.class, AuthProperties.class})
@MapperScan("com.example.aikb.mapper")
public class AiKbAgentApplication {

    public static void main(String[] args) {
        SpringApplication.run(AiKbAgentApplication.class, args);
    }
}
