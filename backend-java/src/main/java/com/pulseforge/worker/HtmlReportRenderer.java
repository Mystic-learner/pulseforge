package com.pulseforge.worker;

import com.pulseforge.model.Evidence;
import com.pulseforge.model.Finding;
import com.pulseforge.model.ReportModel;
import com.pulseforge.model.RuleResult;
import com.pulseforge.model.RunSample;
import com.pulseforge.model.StepVerdict;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;

public final class HtmlReportRenderer {
    private HtmlReportRenderer() {}

    private static final DateTimeFormatter DATE_FMT =
        DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm 'UTC'").withZone(ZoneOffset.UTC);

    private static final String CSS = """
        *{box-sizing:border-box}
        body{font-family:system-ui,-apple-system,sans-serif;margin:0;padding:2rem;
             background:#0f1117;color:#e2e8f0;line-height:1.6;max-width:1100px;margin:0 auto;padding:2rem}
        h1{font-size:1.75rem;margin:0 0 .25rem}
        h2{font-size:1.1rem;font-weight:600;color:#94a3b8;text-transform:uppercase;letter-spacing:.05em;
           margin:2rem 0 1rem;border-bottom:1px solid #1e293b;padding-bottom:.5rem}
        .meta{font-size:.875rem;color:#64748b}
        section{margin-bottom:2rem}
        table{border-collapse:collapse;width:100%;font-size:.875rem}
        th,td{padding:.5rem .75rem;text-align:left;border-bottom:1px solid #1e293b}
        th{color:#94a3b8;font-weight:500}
        .badge{display:inline-block;padding:.2em .6em;border-radius:.25rem;font-size:.75rem;font-weight:600}
        .badge-pass{background:#14532d;color:#4ade80}
        .badge-fail{background:#450a0a;color:#f87171}
        .badge-warn{background:#451a03;color:#fb923c}
        .badge-info{background:#0c1a2e;color:#60a5fa}
        .badge-nodata{background:#1e293b;color:#94a3b8}
        .badge-running{background:#1e1b4b;color:#818cf8}
        .badge-queued{background:#1e293b;color:#94a3b8}
        .badge-completed{background:#14532d;color:#4ade80}
        .badge-failed{background:#450a0a;color:#f87171}
        .badge-cancelled{background:#1e293b;color:#94a3b8}
        .banner{padding:.75rem 1rem;border-radius:.5rem;margin:1rem 0;border-left:4px solid}
        .banner-warning{background:#1c1007;border-color:#b45309}
        .banner-critical{background:#1a0505;border-color:#dc2626}
        .banner-info{background:#0c1a2e;border-color:#3b82f6}
        .finding{background:#0f1823;border:1px solid #1e293b;border-radius:.5rem;
                 padding:1rem;margin-bottom:.75rem}
        .finding-critical{border-left:3px solid #dc2626}
        .finding-warning{border-left:3px solid #f59e0b}
        .finding-info{border-left:3px solid #3b82f6}
        .finding-title{font-weight:600;margin-bottom:.25rem}
        .finding-statement{color:#cbd5e1;font-size:.875rem}
        .evidence-table{margin-top:.5rem;font-size:.8rem}
        .metric-grid{display:grid;grid-template-columns:repeat(auto-fill,minmax(140px,1fr));gap:1rem}
        .metric-card{background:#0f1823;border:1px solid #1e293b;border-radius:.5rem;padding:.75rem 1rem}
        .metric-label{font-size:.75rem;color:#64748b}
        .metric-value{font-size:1.25rem;font-weight:600;color:#e2e8f0}
        .chart-wrap{background:#0f1823;border:1px solid #1e293b;border-radius:.5rem;
                    padding:1rem;margin-bottom:1rem}
        .chart-title{font-size:.875rem;color:#94a3b8;margin-bottom:.5rem}
        svg text{fill:#94a3b8;font-family:system-ui,sans-serif;font-size:11px}
        footer{margin-top:3rem;font-size:.75rem;color:#475569;border-top:1px solid #1e293b;
               padding-top:1rem}
        """;

    public static String render(ReportModel model, List<RunSample> samples) {
        StringBuilder sb = new StringBuilder();
        String name = esc(model.runName());
        String date = formatDate(model.generatedAt());

        sb.append("<!DOCTYPE html>\n<html lang=\"en\">\n<head>\n");
        sb.append("<meta charset=\"UTF-8\">\n");
        sb.append("<meta name=\"viewport\" content=\"width=device-width,initial-scale=1.0\">\n");
        sb.append("<title>PulseForge Report — ").append(name).append("</title>\n");
        sb.append("<style>").append(CSS).append("</style>\n</head>\n<body>\n");

        // Header
        sb.append("<header>\n<h1>").append(name).append("</h1>\n");
        sb.append("<div class=\"meta\">").append(esc(date)).append("</div>\n");
        sb.append("<div style=\"margin-top:.5rem\">");
        sb.append(statusBadge(model.status().name()));
        if (model.verdict() != null) { sb.append(" "); sb.append(verdictBadge(model.verdict())); }
        sb.append("</div>\n");
        if (model.partial()) {
            sb.append("<div class=\"banner banner-warning\" style=\"margin-top:.75rem\">")
              .append("This report is partial: the run did not complete normally (")
              .append(esc(model.status().name().toLowerCase())).append(").</div>\n");
        }
        sb.append("</header>\n");

        // Verdict / SLO
        sb.append("<section id=\"verdict\"><h2>SLO Verdict</h2>\n");
        if (model.sloRules() != null && !model.sloRules().isEmpty()) {
            sb.append("<table><thead><tr><th>Rule</th><th>Limit</th><th>Measured</th><th>Margin</th><th>Result</th></tr></thead><tbody>\n");
            for (RuleResult r : model.sloRules()) {
                sb.append("<tr><td>").append(esc(r.rule())).append("</td>")
                  .append("<td>").append(fmtD(r.limit())).append(" ").append(esc(r.unit())).append("</td>")
                  .append("<td>").append(r.measured() != null ? fmtD(r.measured()) + " " + esc(r.unit()) : "—").append("</td>")
                  .append("<td>").append(marginCell(r.marginPct())).append("</td>")
                  .append("<td>").append(verdictBadge(r.result())).append("</td></tr>\n");
            }
            sb.append("</tbody></table>\n");
        } else {
            sb.append("<p style=\"color:#64748b\">No SLO was set for this run.</p>\n");
        }
        sb.append("</section>\n");

        // Key Numbers
        sb.append("<section id=\"key-numbers\"><h2>Key Numbers</h2>\n<div class=\"metric-grid\">\n");
        ReportModel.KeyNumbers k = model.keyNumbers();
        metric(sb, "Requests",     String.valueOf(k.requests()), "");
        metric(sb, "Success rate", k.successRate() != null ? fmtPct(k.successRate()) : "—", "");
        metric(sb, "p50",          k.p50Ms() != null ? fmtD(k.p50Ms()) : "—", "ms");
        metric(sb, "p95",          k.p95Ms() != null ? fmtD(k.p95Ms()) : "—", "ms");
        metric(sb, "p99",          k.p99Ms() != null ? fmtD(k.p99Ms()) : "—", "ms");
        metric(sb, "Throughput",   k.throughput() != null ? fmtD(k.throughput()) : "—", "req/s");
        metric(sb, "Errors",       String.valueOf(k.errorCount()), "");
        metric(sb, "Duration",     k.actualDurationSeconds() != null ? String.valueOf(k.actualDurationSeconds()) : "—", "s");
        sb.append("</div></section>\n");

        // Findings
        sb.append("<section id=\"findings\"><h2>Findings</h2>\n");
        List<Finding> sorted = model.findings().stream()
            .sorted(Comparator.comparingInt(f -> switch (f.severity()) {
                case CRITICAL -> 0; case WARNING -> 1; default -> 2;
            }))
            .collect(Collectors.toList());
        if (sorted.isEmpty()) {
            sb.append("<p style=\"color:#64748b\">No findings.</p>\n");
        } else {
            for (Finding f : sorted) {
                String cls = switch (f.severity()) {
                    case CRITICAL -> "finding-critical"; case WARNING -> "finding-warning"; default -> "finding-info";
                };
                sb.append("<div class=\"finding ").append(cls).append("\">\n");
                sb.append("<div class=\"finding-title\">").append(severityBadge(f.severity()))
                  .append(" ").append(esc(f.title())).append("</div>\n");
                sb.append("<div class=\"finding-statement\">").append(esc(f.statement())).append("</div>\n");
                if (!f.evidence().isEmpty()) {
                    sb.append("<table class=\"evidence-table\"><thead><tr><th>Label</th><th>Value</th></tr></thead><tbody>\n");
                    for (Evidence e : f.evidence()) {
                        sb.append("<tr><td>").append(esc(e.label())).append("</td><td>")
                          .append(esc(e.value())).append(" ").append(esc(e.unit())).append("</td></tr>\n");
                    }
                    sb.append("</tbody></table>\n");
                }
                sb.append("</div>\n");
            }
        }
        sb.append("</section>\n");

        // Charts
        if (model.stepReport() == null) {
            appendLineCharts(sb, samples, model);
        } else {
            appendStaircaseChart(sb, model);
        }

        // Error breakdown
        sb.append("<section id=\"errors\"><h2>Error Breakdown</h2>\n");
        ReportModel.ErrorBreakdown eb = model.errorBreakdown();
        if (eb.total() == 0) {
            sb.append("<p style=\"color:#64748b\">No errors recorded.</p>\n");
        } else {
            sb.append("<table><thead><tr><th>Category</th><th>Count</th></tr></thead><tbody>\n");
            tableRow(sb, "Total errors", String.valueOf(eb.total()));
            tableRow(sb, "4xx (client errors)", String.valueOf(eb.errors4xx()));
            tableRow(sb, "5xx (server errors)", String.valueOf(eb.errors5xx()));
            tableRow(sb, "Network failures",    String.valueOf(eb.errorsNetwork()));
            if (eb.firstErrorAtSecond() != null) {
                tableRow(sb, "First error at second", String.valueOf(eb.firstErrorAtSecond()));
                tableRow(sb, "Active users at first error", String.valueOf(eb.usersAtFirstError()));
            }
            sb.append("</tbody></table>\n");
        }
        sb.append("</section>\n");

        // Step run table
        if (model.stepReport() != null) {
            sb.append("<section id=\"steps\"><h2>Step Results</h2>\n");
            sb.append("<table><thead><tr><th>Step</th><th>Users</th><th>Verdict</th><th>Requests</th><th>p95 (ms)</th><th>Error rate</th></tr></thead><tbody>\n");
            for (ReportModel.StepSummary s : model.stepReport().steps()) {
                sb.append("<tr><td>").append(s.stepIndex()).append("</td>")
                  .append("<td>").append(s.users()).append("</td>")
                  .append("<td>").append(verdictBadge(s.verdict())).append("</td>")
                  .append("<td>").append(s.requests()).append("</td>")
                  .append("<td>").append(s.p95Ms() != null ? fmtD(s.p95Ms()) : "—").append("</td>")
                  .append("<td>").append(s.errorRate() != null ? fmtPct(s.errorRate()) : "—").append("</td>")
                  .append("</tr>\n");
            }
            sb.append("</tbody></table>\n</section>\n");
        }

        // Config
        sb.append("<section id=\"config\"><h2>How This Was Tested</h2>\n");
        sb.append("<table><thead><tr><th>Setting</th><th>Value</th></tr></thead><tbody>\n");
        if (model.resolvedUrl() != null) {
            tableRow(sb, "Target", model.resolvedUrl());
        }
        if (model.keyNumbers().actualDurationSeconds() != null) {
            tableRow(sb, "Duration", model.keyNumbers().actualDurationSeconds() + " s");
        }
        sb.append("</tbody></table>\n");
        sb.append("<p class=\"meta\">Header names and body are not shown to avoid exposing secrets.</p>\n");
        sb.append("</section>\n");

        // Limits
        sb.append("<section id=\"limits\"><h2>Limits of This Report</h2>\n<ul>\n");
        for (ReportModel.ReportLimit lim : model.limits()) {
            sb.append("<li>").append(esc(lim.text())).append("</li>\n");
        }
        sb.append("</ul></section>\n");

        sb.append("<footer>Generated by PulseForge · ").append(esc(date)).append("</footer>\n");
        sb.append("</body>\n</html>\n");
        return sb.toString();
    }

    // ── Charts ────────────────────────────────────────────────────────────────

    private static void appendLineCharts(StringBuilder sb, List<RunSample> samples, ReportModel model) {
        if (samples.isEmpty()) return;
        sb.append("<section id=\"charts\"><h2>Charts</h2>\n");

        // Latency chart
        Double budget = model.sloRules() != null
            ? model.sloRules().stream().filter(r -> "p95Ms".equals(r.rule()))
                .map(RuleResult::limit).findFirst().orElse(null)
            : null;

        List<double[]> p50s = toSeries(samples, s -> s.p50Ms() != null ? s.p50Ms() : Double.NaN);
        List<double[]> p95s = toSeries(samples, s -> s.p95Ms() != null ? s.p95Ms() : Double.NaN);
        List<double[]> p99s = toSeries(samples, s -> s.p99Ms() != null ? s.p99Ms() : Double.NaN);

        sb.append("<div class=\"chart-wrap\"><div class=\"chart-title\">Latency over Time</div>\n");
        sb.append(lineChart(
            List.of(p50s, p95s, p99s),
            List.of("p50 ms", "p95 ms", "p99 ms"),
            List.of("#3b82f6", "#f59e0b", "#ef4444"),
            budget
        ));
        sb.append("</div>\n");

        // Throughput
        List<double[]> thrSeries = toSeries(samples, s -> (double) s.requests());
        sb.append("<div class=\"chart-wrap\"><div class=\"chart-title\">Throughput (req/s)</div>\n");
        sb.append(lineChart(List.of(thrSeries), List.of("req/s"), List.of("#14b8a6"), null));
        sb.append("</div>\n");

        // Active users
        List<double[]> userSeries = toSeries(samples, s -> (double) s.activeUsers());
        sb.append("<div class=\"chart-wrap\"><div class=\"chart-title\">Active Users</div>\n");
        sb.append(lineChart(List.of(userSeries), List.of("users"), List.of("#8b5cf6"), null));
        sb.append("</div>\n");

        // Error rate (only if any errors)
        boolean hasErrors = samples.stream().anyMatch(s -> s.errors() > 0);
        if (hasErrors) {
            List<double[]> errSeries = toSeries(samples,
                s -> s.requests() > 0 ? (double) s.errors() / s.requests() : 0.0);
            sb.append("<div class=\"chart-wrap\"><div class=\"chart-title\">Error Rate</div>\n");
            sb.append(lineChart(List.of(errSeries), List.of("error rate"), List.of("#ef4444"), null));
            sb.append("</div>\n");
        }

        sb.append("</section>\n");
    }

    private static void appendStaircaseChart(StringBuilder sb, ReportModel model) {
        if (model.stepReport() == null || model.stepReport().steps().isEmpty()) return;
        sb.append("<section id=\"charts\"><h2>Step Chart</h2>\n");
        sb.append("<div class=\"chart-wrap\"><div class=\"chart-title\">p95 Latency per Step</div>\n");

        List<ReportModel.StepSummary> steps = model.stepReport().steps();
        int n = steps.size();
        double maxP95 = steps.stream()
            .filter(s -> s.p95Ms() != null)
            .mapToDouble(ReportModel.StepSummary::p95Ms)
            .max().orElse(100.0);
        // Determine budget from slo rules or stepReport
        Double budget = model.sloRules() != null
            ? model.sloRules().stream().filter(r -> "p95Ms".equals(r.rule()))
                .map(RuleResult::limit).findFirst().orElse(null)
            : null;
        double yMax = Math.max(maxP95, budget != null ? budget : 0) * 1.1;
        if (yMax <= 0) yMax = 100;

        double plotW = 690.0, plotH = 140.0;
        double barW  = plotW / n - 2;

        StringBuilder svgSb = new StringBuilder();
        svgSb.append("<svg viewBox=\"0 0 760 180\" xmlns=\"http://www.w3.org/2000/svg\" style=\"width:100%;height:auto\">\n");

        // Grid lines
        for (int pct : new int[]{25, 50, 75, 100}) {
            double y = 150 - (pct / 100.0) * plotH;
            double val = yMax * pct / 100.0;
            svgSb.append("<line x1=\"60\" y1=\"").append(f2(y)).append("\" x2=\"750\" y2=\"").append(f2(y))
                 .append("\" stroke=\"#1e293b\" stroke-width=\"1\"/>\n");
            svgSb.append("<text x=\"55\" y=\"").append(f2(y + 4)).append("\" text-anchor=\"end\">")
                 .append(fmtI(val)).append("</text>\n");
        }

        // Bars
        for (int i = 0; i < n; i++) {
            ReportModel.StepSummary s = steps.get(i);
            String color = switch (s.verdict()) {
                case "PASS"    -> "#166534";
                case "FAIL"    -> "#7f1d1d";
                default        -> "#1e293b";
            };
            double x = 60 + i * (plotW / n) + 1;
            double bh = s.p95Ms() != null ? (s.p95Ms() / yMax) * plotH : 0;
            double by = 150 - bh;
            svgSb.append("<rect x=\"").append(f2(x)).append("\" y=\"").append(f2(by))
                 .append("\" width=\"").append(f2(barW)).append("\" height=\"").append(f2(bh))
                 .append("\" fill=\"").append(color).append("\"/>\n");
            // x-axis label
            svgSb.append("<text x=\"").append(f2(x + barW / 2)).append("\" y=\"165\" text-anchor=\"middle\">")
                 .append(i).append("</text>\n");
        }

        // Budget line
        if (budget != null && budget > 0) {
            double by = 150 - (budget / yMax) * plotH;
            svgSb.append("<line x1=\"60\" y1=\"").append(f2(by)).append("\" x2=\"750\" y2=\"").append(f2(by))
                 .append("\" stroke=\"#f59e0b\" stroke-width=\"1.5\" stroke-dasharray=\"4 3\"/>\n");
            svgSb.append("<text x=\"752\" y=\"").append(f2(by + 4)).append("\">budget</text>\n");
        }

        // Axes
        svgSb.append("<line x1=\"60\" y1=\"10\" x2=\"60\" y2=\"150\" stroke=\"#334155\" stroke-width=\"1\"/>\n");
        svgSb.append("<line x1=\"60\" y1=\"150\" x2=\"750\" y2=\"150\" stroke=\"#334155\" stroke-width=\"1\"/>\n");
        svgSb.append("<text x=\"30\" y=\"85\" text-anchor=\"middle\" transform=\"rotate(-90,30,85)\">p95 ms</text>\n");

        svgSb.append("</svg>\n");
        sb.append(svgSb);
        sb.append("</div>\n</section>\n");
    }

    private static String lineChart(List<List<double[]>> seriesList, List<String> labels,
                                      List<String> colors, Double budgetLine) {
        double xMin = Double.MAX_VALUE, xMax = -Double.MAX_VALUE, yMax = 0;
        for (List<double[]> series : seriesList) {
            for (double[] pt : series) {
                if (!Double.isNaN(pt[1])) {
                    if (pt[0] < xMin) xMin = pt[0];
                    if (pt[0] > xMax) xMax = pt[0];
                    if (pt[1] > yMax) yMax = pt[1];
                }
            }
        }
        if (budgetLine != null) yMax = Math.max(yMax, budgetLine);
        yMax = yMax * 1.1;
        if (yMax <= 0) yMax = 1;
        if (xMin == Double.MAX_VALUE) xMin = 0;
        if (xMax == -Double.MAX_VALUE) xMax = xMin + 1;
        final double fxMin = xMin, fxMax = xMax, fyMax = yMax;

        StringBuilder svg = new StringBuilder();
        svg.append("<svg viewBox=\"0 0 760 180\" xmlns=\"http://www.w3.org/2000/svg\" style=\"width:100%;height:auto\">\n");

        // Grid lines
        for (int pct : new int[]{25, 50, 75, 100}) {
            double y = 150 - (pct / 100.0) * 140;
            double val = fyMax * pct / 100.0;
            svg.append("<line x1=\"60\" y1=\"").append(f2(y)).append("\" x2=\"750\" y2=\"").append(f2(y))
               .append("\" stroke=\"#1e293b\" stroke-width=\"1\"/>\n");
            svg.append("<text x=\"55\" y=\"").append(f2(y + 4)).append("\" text-anchor=\"end\">")
               .append(fmtI(val)).append("</text>\n");
        }

        // X-axis ticks
        int tickCount = Math.min(5, (int)(fxMax - fxMin) + 1);
        for (int t = 0; t <= tickCount; t++) {
            double xVal = fxMin + (fxMax - fxMin) * t / tickCount;
            double px = px(xVal, fxMin, fxMax);
            svg.append("<text x=\"").append(f2(px)).append("\" y=\"165\" text-anchor=\"middle\">")
               .append((int) xVal).append("s</text>\n");
        }

        // Budget line
        if (budgetLine != null && budgetLine > 0) {
            double by = py(budgetLine, fyMax);
            svg.append("<line x1=\"60\" y1=\"").append(f2(by)).append("\" x2=\"750\" y2=\"").append(f2(by))
               .append("\" stroke=\"#f59e0b\" stroke-width=\"1.5\" stroke-dasharray=\"4 3\"/>\n");
            svg.append("<text x=\"752\" y=\"").append(f2(by + 4)).append("\">budget</text>\n");
        }

        // Data series
        for (int si = 0; si < seriesList.size(); si++) {
            List<double[]> series = seriesList.get(si);
            String color = colors.get(si);
            List<double[]> valid = series.stream().filter(pt -> !Double.isNaN(pt[1])).collect(Collectors.toList());
            if (valid.isEmpty()) continue;
            String points = valid.stream()
                .map(pt -> f2(px(pt[0], fxMin, fxMax)) + "," + f2(py(pt[1], fyMax)))
                .collect(Collectors.joining(" "));
            svg.append("<polyline points=\"").append(points)
               .append("\" fill=\"none\" stroke=\"").append(color)
               .append("\" stroke-width=\"1.5\"/>\n");
        }

        // Legend
        for (int si = 0; si < labels.size(); si++) {
            double lx = 65 + si * 100.0;
            svg.append("<circle cx=\"").append(f2(lx)).append("\" cy=\"175\" r=\"4\" fill=\"").append(colors.get(si)).append("\"/>\n");
            svg.append("<text x=\"").append(f2(lx + 8)).append("\" y=\"179\">").append(esc(labels.get(si))).append("</text>\n");
        }

        // Axes
        svg.append("<line x1=\"60\" y1=\"10\" x2=\"60\" y2=\"150\" stroke=\"#334155\" stroke-width=\"1\"/>\n");
        svg.append("<line x1=\"60\" y1=\"150\" x2=\"750\" y2=\"150\" stroke=\"#334155\" stroke-width=\"1\"/>\n");

        svg.append("</svg>\n");
        return svg.toString();
    }

    private static List<double[]> toSeries(List<RunSample> samples,
                                            java.util.function.Function<RunSample, Double> extractor) {
        List<double[]> pts = new ArrayList<>();
        for (RunSample s : samples) {
            double val = extractor.apply(s);
            pts.add(new double[]{s.elapsedSec(), val});
        }
        return pts;
    }

    // ── SVG math ──────────────────────────────────────────────────────────────

    private static double px(double x, double xMin, double xMax) {
        if (xMax == xMin) return 405.0;
        return 60.0 + (x - xMin) / (xMax - xMin) * 690.0;
    }

    private static double py(double y, double yMax) {
        if (yMax == 0) return 150.0;
        return 150.0 - y / yMax * 140.0;
    }

    private static String f2(double v) {
        return String.format(Locale.ROOT, "%.2f", v);
    }

    private static String fmtI(double v) {
        if (v >= 1000) return String.format(Locale.ROOT, "%.0f", v);
        if (v >= 10)   return String.format(Locale.ROOT, "%.0f", v);
        return String.format(Locale.ROOT, "%.1f", v);
    }

    // ── HTML helpers ──────────────────────────────────────────────────────────

    static String esc(String s) {
        if (s == null) return "";
        return s.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;")
                .replace("'", "&#x27;");
    }

    private static String statusBadge(String status) {
        String cls = switch (status.toUpperCase()) {
            case "COMPLETED" -> "badge-completed";
            case "FAILED"    -> "badge-failed";
            case "CANCELLED" -> "badge-cancelled";
            case "RUNNING"   -> "badge-running";
            default          -> "badge-queued";
        };
        return "<span class=\"badge " + cls + "\">" + esc(status) + "</span>";
    }

    private static String verdictBadge(String verdict) {
        if (verdict == null) return "";
        String cls = switch (verdict.toUpperCase()) {
            case "PASS"    -> "badge-pass";
            case "FAIL"    -> "badge-fail";
            case "NO_DATA" -> "badge-nodata";
            default        -> "badge-info";
        };
        return "<span class=\"badge " + cls + "\">" + esc(verdict) + "</span>";
    }

    private static String severityBadge(Finding.Severity sev) {
        String cls = switch (sev) {
            case CRITICAL -> "badge-fail";
            case WARNING  -> "badge-warn";
            case INFO     -> "badge-info";
        };
        return "<span class=\"badge " + cls + "\">" + sev.name() + "</span>";
    }

    private static String marginCell(Double marginPct) {
        if (marginPct == null) return "—";
        String color = marginPct > 0 ? "#f87171" : "#4ade80";
        String sign  = marginPct > 0 ? "+" : "";
        return "<span style=\"color:" + color + "\">" + sign
            + String.format(Locale.ROOT, "%.1f%%", marginPct) + "</span>";
    }

    private static void metric(StringBuilder sb, String label, String value, String unit) {
        sb.append("<div class=\"metric-card\"><div class=\"metric-label\">").append(esc(label))
          .append("</div><div class=\"metric-value\">").append(esc(value));
        if (unit != null && !unit.isEmpty()) sb.append(" <small>").append(esc(unit)).append("</small>");
        sb.append("</div></div>\n");
    }

    private static void tableRow(StringBuilder sb, String label, String value) {
        sb.append("<tr><td>").append(esc(label)).append("</td><td>").append(esc(value)).append("</td></tr>\n");
    }

    private static String fmtD(double v) {
        if (v == Math.floor(v) && v < 1e9) return String.format(Locale.ROOT, "%.0f", v);
        return String.format(Locale.ROOT, "%.2f", v);
    }

    private static String fmtPct(double v) { return String.format(Locale.ROOT, "%.1f%%", v * 100); }

    private static String formatDate(String isoInstant) {
        try { return DATE_FMT.format(Instant.parse(isoInstant)); }
        catch (Exception e) { return isoInstant != null ? isoInstant : ""; }
    }
}
