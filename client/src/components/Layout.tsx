import { useEffect, useState } from "react";
import { FileText, GitCompareArrows, History, LayoutDashboard, Menu, Settings2, ShieldCheck, X, Zap } from "lucide-react";
import { useLocation } from "wouter";
import { Mark } from "@/components/Mark";
import { api } from "@/lib/api";

const BASE = import.meta.env.VITE_API_BASE_URL || "http://localhost:8080/api";
const SWAGGER_URL = BASE.replace(/\/api$/, "") + "/swagger-ui.html";

function HealthDot() {
  const [up, setUp] = useState<boolean | null>(null);
  useEffect(() => {
    let alive = true;
    function check() {
      api.health()
        .then(() => { if (alive) setUp(true); })
        .catch(() => { if (alive) setUp(false); });
    }
    check();
    const id = setInterval(check, 10_000);
    return () => { alive = false; clearInterval(id); };
  }, []);
  return (
    <div className="demo-callout">
      <Zap size={16} />
      <div>
        <strong>API</strong>
        <span style={{ color: up === null ? "#78818b" : up ? "#4caf7d" : "#e05252" }}>
          {up === null ? "checking…" : up ? "reachable" : "unreachable"}
        </span>
      </div>
      <span
        className="live-dot"
        style={{ background: up === null ? "#78818b" : up ? "#4caf7d" : "#e05252" }}
      />
    </div>
  );
}

const NAV = [
  ["/", LayoutDashboard, "Overview"],
  ["/configure", Settings2, "Test configuration"],
  ["/runs", History, "Run history"],
  ["/slos", ShieldCheck, "SLO profiles"],
  ["/compare", GitCompareArrows, "Compare runs"],
  ["/report", FileText, "Performance report"],
] as const;

export function Layout({ children }: { children: React.ReactNode }) {
  const [loc, navigate] = useLocation();
  const [mobile, setMobile] = useState(false);

  return (
    <div className="app-shell">
      <aside className={`sidebar ${mobile ? "sidebar-open" : ""}`}>
        <div className="sidebar-top">
          <div className="brand">
            <Mark />
            <div>
              <div className="wordmark">Pulse<span>Forge</span></div>
              <div className="brand-sub">API reliability lab</div>
            </div>
          </div>
          <button className="mobile-close" onClick={() => setMobile(false)}>
            <X size={18} />
          </button>
        </div>

        <nav className="nav-list">
          {NAV.map(([href, Icon, label]) => (
            <button
              key={href}
              className={`nav-item ${loc === href ? "nav-active" : ""}`}
              onClick={() => { navigate(href); setMobile(false); }}
            >
              <Icon size={17} />
              <span>{label}</span>
            </button>
          ))}
        </nav>

        <div className="sidebar-bottom">
          <HealthDot />
          <a
            href={SWAGGER_URL}
            target="_blank"
            rel="noreferrer"
            className="nav-item"
          >
            <FileText size={17} />
            <span>API docs</span>
          </a>
        </div>
      </aside>

      <main className="main-shell">
        <header className="topbar">
          <button className="mobile-menu" onClick={() => setMobile(true)}>
            <Menu size={20} />
          </button>
          <div className="top-product">
            <Mark small />
            <span>PulseForge</span>
          </div>
        </header>
        {children}
      </main>
    </div>
  );
}
