import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.*;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicInteger;

public class DemoService {
  static final int DB_LATENCY      = Integer.parseInt(System.getenv().getOrDefault("DEMO_DB_LATENCY_MS",       "80"));
  static final int EXTERNAL_LATENCY= Integer.parseInt(System.getenv().getOrDefault("DEMO_EXTERNAL_LATENCY_MS","180"));
  static final int CAPACITY        = Integer.parseInt(System.getenv().getOrDefault("DEMO_CAPACITY",            "20"));
  static final int SERVICE_MS      = Integer.parseInt(System.getenv().getOrDefault("DEMO_SERVICE_MS",          "50"));
  static final int QUEUE_DEPTH     = Integer.parseInt(System.getenv().getOrDefault("DEMO_QUEUE",               "40"));

  // Fair semaphore limits concurrent handlers; inflight tracks total to enforce queue limit
  static final Semaphore SLOTS    = new Semaphore(CAPACITY, true);
  static final AtomicInteger INFLIGHT = new AtomicInteger(0);

  public static void main(String[] args) throws Exception {
    HttpServer server = HttpServer.create(new InetSocketAddress(8081), 0);
    server.createContext("/health", e -> respond(e, 200, "{\"status\":\"ok\"}"));
    server.createContext("/api/checkout",       e -> { sleep(DB_LATENCY);        respond(e, 200, "{\"checkoutId\":\"demo-42\",\"status\":\"ready\"}"); });
    server.createContext("/api/n-plus-one",     e -> { for (int i=0;i<8;i++) sleep(DB_LATENCY); respond(e, 200, "{\"items\":8,\"warning\":\"intentional N+1 query\"}"); });
    server.createContext("/api/slow-external",  e -> { sleep(EXTERNAL_LATENCY);  respond(e, 200, "{\"provider\":\"demo-external\",\"warning\":\"intentional downstream delay\"}"); });
    server.createContext("/api/inefficient",    e -> { sleep(DB_LATENCY*3);      respond(e, 200, "{\"warning\":\"intentional inefficient endpoint\"}"); });
    server.createContext("/api/pool-exhaustion",e -> { sleep(DB_LATENCY*5);      respond(e, 503, "{\"error\":\"connection pool exhausted\"}"); });
    server.createContext("/api/capacity",       DemoService::handleCapacity);
    server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
    server.start();
    System.out.printf("Demo service on :8081  capacity=%d service_ms=%d queue=%d%n", CAPACITY, SERVICE_MS, QUEUE_DEPTH);
  }

  static void handleCapacity(HttpExchange e) throws IOException {
    int current = INFLIGHT.incrementAndGet();
    // If total in-flight exceeds capacity + queue, shed immediately
    if (current > CAPACITY + QUEUE_DEPTH) {
      INFLIGHT.decrementAndGet();
      respond(e, 503, "{\"error\":\"queue full\",\"capacity\":" + CAPACITY + ",\"queue\":" + QUEUE_DEPTH + "}");
      return;
    }
    try {
      SLOTS.acquire();
      try {
        sleep(SERVICE_MS);
        respond(e, 200, "{\"ok\":true,\"serviceMs\":" + SERVICE_MS + "}");
      } finally {
        SLOTS.release();
      }
    } catch (InterruptedException ex) {
      Thread.currentThread().interrupt();
      respond(e, 503, "{\"error\":\"interrupted\"}");
    } finally {
      INFLIGHT.decrementAndGet();
    }
  }

  static void sleep(long ms) { try { Thread.sleep(ms); } catch (InterruptedException e) { Thread.currentThread().interrupt(); } }
  static void respond(HttpExchange e, int code, String body) throws IOException { byte[] b=body.getBytes(StandardCharsets.UTF_8); e.getResponseHeaders().set("Content-Type","application/json"); e.sendResponseHeaders(code,b.length); try(OutputStream out=e.getResponseBody()){out.write(b);} }
}
