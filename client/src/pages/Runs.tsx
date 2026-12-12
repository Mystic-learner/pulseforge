import { Layout } from "@/components/Layout";
import { Status } from "@/components/Status";
import { useRuns } from "@/hooks/useRuns";
import { fmt } from "@/lib/api";

export default function Runs() {
  const { runs } = useRuns();

  return (
    <Layout>
      <div className="page">
        <div className="page-heading">
          <div>
            <div className="heading-kicker"><span className="signal-bar" /> RUN HISTORY</div>
            <h1>Recorded load tests</h1>
            <p className="lede">Every row is sourced from the run lifecycle API.</p>
          </div>
        </div>

        <section className="panel table-panel">
          <div className="table-head">
            <span>Run</span>
            <span>Pattern</span>
            <span>Users</span>
            <span>Requests</span>
            <span>p95 latency</span>
            <span>Status</span>
          </div>
          {runs.length ? runs.map(r => (
            <div className="table-row" key={r.id}>
              <span>
                <strong>{r.request.name}</strong>
                <small>{r.id}</small>
              </span>
              <span className="mono">{r.request.pattern}</span>
              <span className="mono">{r.request.users}</span>
              <span className="mono">{r.metrics.requestCount ? fmt(r.metrics.requestCount) : "No data available"}</span>
              <span className="mono">{fmt(r.metrics.p95Ms, " ms")}</span>
              <span>
                <Status tone={r.status === "COMPLETED" ? "green" : r.status === "FAILED" ? "red" : "amber"}>
                  {r.status.toLowerCase()}
                </Status>
                {r.failureReason && <small style={{ display: "block", color: "#78818b", marginTop: 2 }}>{r.failureReason}</small>}
              </span>
            </div>
          )) : (
            <div className="no-data">No data available<span>Start a confirmed test to create a real run.</span></div>
          )}
        </section>
      </div>
    </Layout>
  );
}
