package com.pulseforge.worker;

import com.pulseforge.model.Sample;

import java.util.ArrayList;
import java.util.List;

/**
 * Short-lived in-memory replay buffer — at most maxSize samples per run.
 * Supports reconnect: a client that sends Last-Event-ID receives only what it missed.
 */
public class SampleBuffer {
    public record Entry(int id, Sample sample) {}

    private final List<Entry> entries = new ArrayList<>();
    private final int maxSize;
    private int nextId = 0;

    public SampleBuffer(int maxSize) {
        this.maxSize = maxSize;
    }

    public synchronized int add(Sample sample) {
        int id = nextId++;
        entries.add(new Entry(id, sample));
        if (entries.size() > maxSize) {
            entries.remove(0);
        }
        return id;
    }

    public synchronized List<Entry> since(int fromId) {
        return entries.stream().filter(e -> e.id() > fromId).toList();
    }

    public synchronized int lastId() {
        return nextId - 1;
    }
}
