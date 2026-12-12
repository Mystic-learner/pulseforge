import { Toaster } from "sonner";
import { Route, Switch } from "wouter";
import Overview from "@/pages/Overview";
import Configure from "@/pages/Configure";
import Runs from "@/pages/Runs";
import RunDetail from "@/pages/RunDetail";
import Slos from "@/pages/Slos";
import Compare from "@/pages/Compare";
import Report, { ReportIndex } from "@/pages/Report";
import NotFound from "@/pages/NotFound";

export default function App() {
  return (
    <>
      <Toaster theme="dark" />
      <Switch>
        <Route path="/" component={Overview} />
        <Route path="/configure" component={Configure} />
        <Route path="/runs" component={Runs} />
        <Route path="/runs/:id/report" component={Report} />
        <Route path="/runs/:id" component={RunDetail} />
        <Route path="/slos" component={Slos} />
        <Route path="/compare" component={Compare} />
        <Route path="/report" component={ReportIndex} />
        <Route component={NotFound} />
      </Switch>
    </>
  );
}
