export function Metric({
  label,
  value,
  note,
  accent = "",
}: {
  label: string;
  value: string;
  note: string;
  accent?: string;
}) {
  return (
    <div className={`metric-card ${accent}`}>
      <p className="eyebrow">{label}</p>
      <div className="metric-value">{value}</div>
      <p className="metric-note">{note}</p>
    </div>
  );
}
