package com.carrito.config;

import com.carrito.common.JsonHttp;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class HttpConfig {

    @Bean
    public JsonHttp jsonHttp(ObjectMapper mapper) {
        return new JsonHttp(mapper, Duration.ofSeconds(4));
    }
}
