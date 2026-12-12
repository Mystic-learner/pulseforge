import { Badge } from "@/components/ui/badge";

export function Status({
  children,
  tone = "amber",
}: {
  children: React.ReactNode;
  tone?: string;
}) {
  return (
    <Badge className={`status status-${tone}`}>
      <span className="status-dot" />
      {children}
    </Badge>
  );
}
