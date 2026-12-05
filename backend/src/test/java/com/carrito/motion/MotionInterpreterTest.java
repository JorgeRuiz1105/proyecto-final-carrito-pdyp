package com.carrito.motion;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.carrito.common.ApiException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

class MotionInterpreterTest {

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void parsesPlainJson() {
        MotionPlan plan = MotionInterpreter.parse(
                "{\"message\":\"Avanzo y giro\",\"steps\":[{\"action\":\"forward\",\"value\":50},"
                        + "{\"action\":\"left\",\"value\":90}]}", mapper);
        assertEquals("Avanzo y giro", plan.message());
        assertEquals(2, plan.steps().size());
        assertEquals(new Step("left", 90), plan.steps().get(1));
    }

    @Test
    void toleratesCodeFencesAndMissingFields() {
        MotionPlan plan = MotionInterpreter.parse("```json\n{\"message\": \"Nada que hacer\"}\n```", mapper);
        assertEquals("Nada que hacer", plan.message());
        assertTrue(plan.steps().isEmpty());
    }

    @Test
    void failsWithoutJson() {
        assertThrows(ApiException.class, () -> MotionInterpreter.parse("Lo siento, no puedo.", mapper));
    }
}
