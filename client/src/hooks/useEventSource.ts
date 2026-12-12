import { useEffect, useRef, useState } from "react";
import type { Sample, RunStatus } from "@/types";

export type ConnectionState = "connecting" | "live" | "reconnecting" | "ended";

export type EventSourceState = {
  samples: Sample[];
  connectionState: ConnectionState;
  runStatus: RunStatus | null;
  failureReason: string | null;
};

const MAX_SAMPLES = 600;

export function useEventSource(url: string | null): EventSourceState {
  const [samples, setSamples] = useState<Sample[]>([]);
  const [connectionState, setConnectionState] = useState<ConnectionState>("connecting");
  const [runStatus, setRunStatus] = useState<RunStatus | null>(null);
  const [failureReason, setFailureReason] = useState<string | null>(null);
  const seenSeconds = useRef<Set<number>>(new Set());

  useEffect(() => {
    if (!url) return;

    // Native EventSource: automatically sends Last-Event-ID header on reconnect
    // and handles retries with its own backoff. We just need to reflect its readyState.
    const es = new EventSource(url);

    es.onopen = () => setConnectionState("live");

    es.onerror = () => {
      // readyState: 0=CONNECTING (retrying), 2=CLOSED (gave up after server error)
      setConnectionState(es.readyState === EventSource.CLOSED ? "ended" : "reconnecting");
    };

    es.addEventListener("sample", (e: MessageEvent) => {
      try {
        const sample: Sample = JSON.parse(e.data);
        // De-duplicate: late-join replay can overlap with live events
        if (seenSeconds.current.has(sample.second)) return;
        seenSeconds.current.add(sample.second);
        setSamples(prev => {
          const next = [...prev, sample];
          return next.length > MAX_SAMPLES ? next.slice(next.length - MAX_SAMPLES) : next;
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

  return { samples, connectionState, runStatus, failureReason };
}
