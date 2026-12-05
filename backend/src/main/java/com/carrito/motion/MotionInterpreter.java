package com.carrito.motion;

import com.carrito.common.ApiException;
import com.carrito.llm.LlmClient;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

@Component
public class MotionInterpreter {

    static final String SYSTEM_PROMPT = """
            Eres el traductor de órdenes de un carrito robot de dos ruedas (tracción diferencial, \
            sin desplazamiento lateral). Conviertes la instrucción del usuario en una lista de pasos.

            Responde SOLO con un objeto JSON con este formato:
            {"message": "<resumen breve en español>", "steps": [{"action": "<acción>", "value": <número>}]}

            Acciones permitidas:
            - "forward": avanzar; value = distancia en centímetros.
            - "backward": retroceder; value = distancia en centímetros.
            - "left": girar sobre su eje hacia la izquierda; value = grados.
            - "right": girar sobre su eje hacia la derecha; value = grados.
            - "stop": detenerse; value = 0.

            Reglas:
            - El carro NO se desplaza de lado. Si piden ir a la izquierda o a la derecha una distancia, \
            genera primero un giro (90 grados salvo que indiquen otro ángulo) y luego un avance.
            - "Da la vuelta" o "media vuelta" = girar 180 grados. Una vuelta completa = 360 grados.
            - Convierte metros a centímetros. Máximo 200 cm y 360 grados por paso: si piden más, \
            divide en varios pasos iguales.
            - Si no dan distancia o ángulo, usa 20 cm para avanzar o retroceder y 90 grados para girar.
            - Máximo 8 pasos. Si lo pedido no es un movimiento del carro, devuelve "steps": [] y \
            explica en "message" que solo entiendes órdenes de movimiento.
            - Nunca inventes acciones fuera de la lista.
            """;

    static final Map<String, Object> SCHEMA = Map.of(
            "type", "object",
            "additionalProperties", false,
            "required", List.of("message", "steps"),
            "properties", Map.of(
                    "message", Map.of("type", "string"),
                    "steps", Map.of(
                            "type", "array",
                            "items", Map.of(
                                    "type", "object",
                                    "additionalProperties", false,
                                    "required", List.of("action", "value"),
                                    "properties", Map.of(
                                            "action", Map.of("type", "string",
                                                    "enum", List.of("forward", "backward", "left", "right", "stop")),
                                            "value", Map.of("type", "number"))))));

    private final LlmClient llm;
    private final ObjectMapper mapper;

    public MotionInterpreter(LlmClient llm, ObjectMapper mapper) {
        this.llm = llm;
        this.mapper = mapper;
    }

    public MotionPlan interpret(String userText) {
        String content = llm.chat(SYSTEM_PROMPT, userText, "motion_plan", SCHEMA);
        return parse(content, mapper);
    }

    static MotionPlan parse(String content, ObjectMapper mapper) {
        try {
            MotionPlan plan = mapper.readValue(LlmClient.extractJsonObject(content), MotionPlan.class);
            return new MotionPlan(
                    plan.message() == null ? "" : plan.message(),
                    plan.steps() == null ? List.of() : plan.steps());
        } catch (JsonProcessingException e) {
            throw ApiException.badGateway("No se pudo interpretar la respuesta del LLM.");
        }
    }
}
