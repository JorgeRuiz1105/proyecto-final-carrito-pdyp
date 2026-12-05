package com.carrito.motion;

import com.carrito.common.ApiException;
import java.util.concurrent.atomic.AtomicBoolean;
import org.springframework.stereotype.Component;

@Component
public class ControlArbiter {

    private final AtomicBoolean vlaActive = new AtomicBoolean(false);

    public boolean tryAcquireForVla() {
        return vlaActive.compareAndSet(false, true);
    }

    public void releaseVla() {
        vlaActive.set(false);
    }

    public boolean vlaActive() {
        return vlaActive.get();
    }

    public void requireManualControl() {
        if (vlaActive.get()) {
            throw ApiException.conflict("El VLA está controlando el carro. Detenlo antes de dar otra orden.");
        }
    }
}
