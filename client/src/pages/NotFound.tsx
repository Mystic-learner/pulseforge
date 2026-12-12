import { useLocation } from "wouter";
import { Layout } from "@/components/Layout";
import { Button } from "@/components/ui/button";

export default function NotFound() {
  const [, navigate] = useLocation();
  return (
    <Layout>
      <div className="page narrow-page" style={{ textAlign: "center", paddingTop: "4rem" }}>
        <p className="eyebrow">404</p>
        <h1>Page not found</h1>
        <p className="lede">This route doesn't exist.</p>
        <Button className="amber-button" onClick={() => navigate("/")}>Go to Overview</Button>
      </div>
    </Layout>
  );
}
