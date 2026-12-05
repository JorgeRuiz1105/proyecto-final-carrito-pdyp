package com.carrito.motion;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.carrito.common.ApiException;
import java.util.Collections;
import java.util.List;
import org.junit.jupiter.api.Test;

class PlanValidatorTest {

    private final PlanValidator validator = new PlanValidator(200, 360, 8);

    @Test
    void acceptsValidPlanAndNormalizesActions() {
        List<Step> clean = validator.validate(List.of(new Step(" Forward ", 50), new Step("LEFT", 90),
                new Step("stop", 99)));
        assertEquals(new Step("forward", 50), clean.get(0));
        assertEquals(new Step("left", 90), clean.get(1));
        assertEquals(new Step("stop", 0), clean.get(2));
    }

    @Test
    void emptyPlanIsAllowed() {
        assertTrue(validator.validate(List.of()).isEmpty());
        assertTrue(validator.validate(null).isEmpty());
    }

    @Test
    void rejectsUnknownActionsAndOutOfRangeValues() {
        assertThrows(ApiException.class, () -> validator.validate(List.of(new Step("jump", 10))));
        assertThrows(ApiException.class, () -> validator.validate(List.of(new Step("forward", 0))));
        assertThrows(ApiException.class, () -> validator.validate(List.of(new Step("forward", 201))));
        assertThrows(ApiException.class, () -> validator.validate(List.of(new Step("right", 361))));
        assertThrows(ApiException.class, () -> validator.validate(List.of(new Step("forward", Double.NaN))));
    }

    @Test
    void rejectsTooManySteps() {
        List<Step> nine = Collections.nCopies(9, new Step("forward", 10));
        assertThrows(ApiException.class, () -> validator.validate(nine));
    }
}
