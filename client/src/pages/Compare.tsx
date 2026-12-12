import { Layout } from "@/components/Layout";
import { Metric } from "@/components/Metric";
import { useRuns } from "@/hooks/useRuns";
import { fmt } from "@/lib/api";

export default function Compare() {
  const { runs } = useRuns();
  const [a, b] = runs;

  return (
    <Layout>
      <div className="page">
        <div className="page-heading">
          <div>
            <div className="heading-kicker"><span className="signal-bar" /> RUN COMPARISON</div>
            <h1>Compare two signals</h1>
            <p className="lede">No deltas are calculated unless two real completed runs are available.</p>
          </div>
        </div>

        {a && b ? (
          <>
            <div className="compare-select">
              <div><span className="eyebrow">CURRENT</span><strong>{a.request.name}</strong></div>
              <div className="vs">VS</div>
              <div><span className="eyebrow">REFERENCE</span><strong>{b.request.name}</strong></div>
            </div>
            <div className="metrics-grid">
              <Metric
                label="p95 delta"
                value={a.metrics.p95Ms !== null && b.metrics.p95Ms !== null
                  ? fmt(a.metrics.p95Ms - b.metrics.p95Ms, " ms")
                  : "No data available"}
                note="derived from two observed runs"
                accent="metric-amber"
              />
              <Metric
                label="throughput delta"
                value={a.metrics.throughput !== null && b.metrics.throughput !== null
                  ? fmt(a.metrics.throughput - b.metrics.throughput, " req/s")
                  : "No data available"}
                note="derived from two observed runs"
              />
              <Metric
                label="error rate delta"
                value={a.metrics.errorRate !== null && b.metrics.errorRate !== null
                  ? fmt((a.metrics.errorRate - b.metrics.errorRate) * 100, " pp")
                  : "No data available"}
                note="percentage points, derived from two observed runs"
              />
            </div>
          </>
        ) : (
          <div className="panel no-data">
            No data available
            <span>Complete at least two real load tests to compare them.</span>
          </div>
        )}
      </div>
    </Layout>
  );
}
