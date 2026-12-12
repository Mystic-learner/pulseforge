import { useEffect, useState } from "react";
import { api } from "@/lib/api";
import type { Run } from "@/types";

export function useRuns() {
  const [runs, setRuns] = useState<Run[]>([]);
  const [apiDown, setApiDown] = useState(false);

  const refresh = () =>
    api.getRuns()
      .then(r => { setRuns(r); setApiDown(false); })
      .catch(() => setApiDown(true));

  useEffect(() => {
    refresh();
    // Reduced to 10s — live data comes via SSE on the detail page, not here.
    const id = setInterval(refresh, 10_000);
    return () => clearInterval(id);
  }, []);

  return { runs, apiDown, refresh };
}
