import { useEffect, useRef, useState } from "react";
import type { Sample, RunStatus, RunStepResult } from "@/types";

export type ConnectionState = "connecting" | "live" | "reconnecting" | "ended";

export type EventSourceState = {
  samples: Sample[];
  steps: RunStepResult[];
  connectionState: ConnectionState;
  runStatus: RunStatus | null;
  failureReason: string | null;
};

const MAX_SAMPLES = 600;

export function useEventSource(url: string | null): EventSourceState {
  const [samples, setSamples] = useState<Sample[]>([]);
  const [steps, setSteps] = useState<RunStepResult[]>([]);
  const [connectionState, setConnectionState] = useState<ConnectionState>("connecting");
  const [runStatus, setRunStatus] = useState<RunStatus | null>(null);
  const [failureReason, setFailureReason] = useState<string | null>(null);
  const seenSeconds = useRef<Set<number>>(new Set());

  useEffect(() => {
    if (!url) return;

    // Native EventSource: automatically sends Last-Event-ID header on reconnect
    const es = new EventSource(url);

    es.onopen = () => setConnectionState("live");

    es.onerror = () => {
      setConnectionState(es.readyState === EventSource.CLOSED ? "ended" : "reconnecting");
    };

    es.addEventListener("sample", (e: MessageEvent) => {
      try {
        const sample: Sample = JSON.parse(e.data);
        if (seenSeconds.current.has(sample.second)) return;
        seenSeconds.current.add(sample.second);
        setSamples(prev => {
          const next = [...prev, sample];
          return next.length > MAX_SAMPLES ? next.slice(next.length - MAX_SAMPLES) : next;
        });
      } catch {}
    });

    es.addEventListener("step", (e: MessageEvent) => {
      try {
        const step: RunStepResult = JSON.parse(e.data);
        // Upsert by stepIndex: same step arriving again (replay) replaces previous
        setSteps(prev => {
          const idx = prev.findIndex(s => s.stepIndex === step.stepIndex);
          if (idx >= 0) {
            const next = [...prev];
            next[idx] = step;
            return next;
          }
          return [...prev, step].sort((a, b) => a.stepIndex - b.stepIndex);
        });
      } catch {}
    });

    es.addEventListener("status", (e: MessageEvent) => {
      try {
        const payload = JSON.parse(e.data);
        setRunStatus(payload.status as RunStatus);
        if (payload.reason) setFailureReason(payload.reason);
      } catch {}
    });

    es.addEventListener("done", (e: MessageEvent) => {
      try {
        const payload = JSON.parse(e.data);
        setRunStatus(payload.status as RunStatus);
        if (payload.reason) setFailureReason(payload.reason);
      } catch {}
      setConnectionState("ended");
      es.close();
    });

    return () => {
      es.close();
      seenSeconds.current.clear();
    };
  }, [url]);

  return { samples, steps, connectionState, runStatus, failureReason };
}
