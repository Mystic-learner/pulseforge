import { useEffect, useState } from "react";
import { api } from "@/lib/api";
import type { Run } from "@/types";

export function useRuns() {
  const [runs, setRuns] = useState<Run[]>([]);
  const [apiDown, setApiDown] = useState(false);

  const refresh = () =>
    api.getRuns()
      .then(r => { setRuns(r); setApiDown(false); })
      .catch(() => { setApiDown(true); });

  useEffect(() => {
    refresh();
    const id = setInterval(refresh, 2000);
    return () => clearInterval(id);
  }, []);

  return { runs, apiDown, refresh };
}
