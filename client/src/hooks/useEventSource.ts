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

/**
 * Subscribes to a run's SSE stream. Handles reconnect automatically
 * (native EventSource retries on drop; Last-Event-ID is tracked and sent on reconnect).
 */
export function useEventSource(url: string | null): EventSourceState {
  const [samples, setSamples] = useState<Sample[]>([]);
  const [connectionState, setConnectionState] = useState<ConnectionState>("connecting");
  const [runStatus, setRunStatus] = useState<RunStatus | null>(null);
  const [failureReason, setFailureReason] = useState<string | null>(null);

  // Track last event id for reconnect URL construction
  const lastIdRef = useRef<string>("");

  useEffect(() => {
    if (!url) return;

    let es: EventSource;
    let dead = false;

    function connect() {
      if (dead) return;
      // Append Last-Event-ID as a query param (EventSource doesn't expose header setting)
      const connectUrl = lastIdRef.current
        ? `${url}?lastEventId=${encodeURIComponent(lastIdRef.current)}`
        : url;
      es = new EventSource(connectUrl);

      es.onopen = () => setConnectionState("live");

      es.onerror = () => {
        if (dead) return;
        setConnectionState(es.readyState === EventSource.CLOSED ? "reconnecting" : "reconnecting");
      };

      es.addEventListener("sample", (e: MessageEvent) => {
        if (e.lastEventId) lastIdRef.current = e.lastEventId;
        try {
          const sample: Sample = JSON.parse(e.data);
          setSamples(prev => {
            const next = [...prev, sample];
            return next.length > MAX_SAMPLES ? next.slice(next.length - MAX_SAMPLES) : next;
          });
        } catch {}
      });

      es.addEventListener("status", (e: MessageEvent) => {
        if (e.lastEventId) lastIdRef.current = e.lastEventId;
        try {
          const payload = JSON.parse(e.data);
          setRunStatus(payload.status as RunStatus);
          if (payload.reason) setFailureReason(payload.reason);
        } catch {}
      });

      es.addEventListener("done", (e: MessageEvent) => {
        if (e.lastEventId) lastIdRef.current = e.lastEventId;
        try {
          const payload = JSON.parse(e.data);
          setRunStatus(payload.status as RunStatus);
          if (payload.reason) setFailureReason(payload.reason);
        } catch {}
        setConnectionState("ended");
        es.close();
      });

      es.addEventListener("keepalive", () => {
        // no-op — just prevents proxy disconnects
      });
    }

    connect();

    return () => {
      dead = true;
      es?.close();
    };
  }, [url]);

  return { samples, connectionState, runStatus, failureReason };
}
