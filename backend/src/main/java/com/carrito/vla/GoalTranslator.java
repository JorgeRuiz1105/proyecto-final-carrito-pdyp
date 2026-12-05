package com.carrito.vla;

import com.carrito.llm.LlmClient;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

// OmniVLA se entrenó con instrucciones cortas en inglés.
@Component
public class GoalTranslator {

    private static final Logger log = LoggerFactory.getLogger(GoalTranslator.class);

    public record Goal(String goalEn, String targetEs, boolean translated) {
    }

    static final String PROMPT = """
            You prepare instructions for a small ground robot that is driven by OmniVLA, a \
            language-conditioned navigation model. Given an instruction in Spanish, return:
            - goal_en: the short English phrase OmniVLA expects, max 8 words, lowercase. For "go to an \
            object" instructions use only the object description with its color or brand, e.g. \
            "ve hacia la botella de Coca-Cola" -> "coca-cola bottle", "acércate a la silla roja" -> \
            "red chair", "ve a la puerta" -> "door". For behaviors use a short command, e.g. \
            "sigue la pared" -> "move along the wall".
            - target_es: the same target in short Spanish, e.g. "la silla roja", "la puerta".
            """;

    static final Map<String, Object> SCHEMA = Map.of(
            "type", "object",
            "additionalProperties", false,
            "required", List.of("goal_en", "target_es"),
            "properties", Map.of(
                    "goal_en", Map.of("type", "string"),
                    "target_es", Map.of("type", "string")));

    private final LlmClient llm;
    private final ObjectMapper mapper;

    public GoalTranslator(LlmClient llm, ObjectMapper mapper) {
        this.llm = llm;
        this.mapper = mapper;
    }

    public Goal translate(String instruction) {
        if (!llm.configured()) {
            return new Goal(instruction, instruction, false);
        }
        try {
            String content = llm.chat(PROMPT, instruction, "vla_goal", SCHEMA);
            JsonNode json = mapper.readTree(LlmClient.extractJsonObject(content));
            String goalEn = json.path("goal_en").asText("").trim();
            String targetEs = json.path("target_es").asText("").trim();
            if (goalEn.isEmpty() || goalEn.length() > 150) {
                return new Goal(instruction, instruction, false);
            }
            return new Goal(goalEn, targetEs.isEmpty() ? instruction : targetEs, true);
        } catch (Exception e) {
            log.warn("No se pudo traducir la instrucción del VLA: {}", e.getMessage());
            return new Goal(instruction, instruction, false);
        }
    }
}
