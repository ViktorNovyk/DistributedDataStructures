package com.example.ds.raft.config;

import com.example.ds.raft.core.RaftLifecycle;
import java.util.Objects;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;

/** Starts consensus after Spring construction and stops callbacks during context shutdown. */
@Component
public final class RaftNodeLifecycle implements SmartLifecycle {

    private final RaftLifecycle lifecycle;

    public RaftNodeLifecycle(RaftLifecycle lifecycle) {
        this.lifecycle = Objects.requireNonNull(lifecycle, "lifecycle");
    }

    @Override
    public void start() {
        lifecycle.start();
    }

    @Override
    public void stop() {
        lifecycle.stop();
    }

    @Override
    public boolean isRunning() {
        return lifecycle.isRunning();
    }

    @Override
    public boolean isAutoStartup() {
        return true;
    }

    @Override
    public int getPhase() {
        return 0;
    }
}
