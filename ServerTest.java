import java.io.IOException;
import java.net.InetAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;

/** Plain Java tests, no library needed. Run: java ServerTest */
public class ServerTest {
    static int checks, failed;

    static void check(String name, boolean ok) {
        checks++;
        if (!ok) { failed++; System.out.println("FAIL: " + name); }
    }

    /** Sends raw text and returns the raw response. */
    static String send(int port, String request) throws IOException {
        try (Socket s = new Socket(InetAddress.getLoopbackAddress(), port)) {
            s.setSoTimeout(10000);
            s.getOutputStream().write(request.getBytes(StandardCharsets.US_ASCII));
            s.shutdownOutput();
            return new String(s.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    static String get(int port, String path) throws IOException {
        return send(port, "GET " + path + " HTTP/1.1\r\nHost: localhost\r\n\r\n");
    }

    static void testCache() {
        LruCache<String, Integer> c = new LruCache<>(2);
        c.put("a", 1);
        c.put("b", 2);
        c.get("a");          // "b" is now the oldest
        c.put("c", 3);
        check("oldest entry removed", c.get("b") == null);
        check("recent entries kept", c.get("a") == 1 && c.get("c") == 3);
        c.put("a", 9);
        check("value updated", c.get("a") == 9);
    }

    static void testPool() throws InterruptedException {
        ThreadPool pool = new ThreadPool(4, 1000);
        AtomicInteger done = new AtomicInteger();
        pool.submit(() -> { throw new RuntimeException("expected in test"); });
        for (int i = 0; i < 500; i++) pool.submit(done::incrementAndGet);
        pool.shutdown();
        check("all tasks ran", done.get() == 500);
        check("no tasks after shutdown", !pool.submit(() -> { }));

        ThreadPool small = new ThreadPool(1, 1);
        CountDownLatch started = new CountDownLatch(1), release = new CountDownLatch(1);
        small.submit(() -> {
            started.countDown();
            try { release.await(); } catch (InterruptedException e) { }
        });
        started.await();
        check("queue has room", small.submit(() -> { }));
        check("full queue rejects", !small.submit(() -> { }));
        release.countDown();
        small.shutdown();
    }

    static void testServer() throws Exception {
        Path dir = Files.createTempDirectory("server-test");
        Path root = Files.createDirectory(dir.resolve("www"));
        Files.writeString(root.resolve("index.html"), "<h1>home</h1>");
        Files.writeString(root.resolve("a b.txt"), "space");
        Files.writeString(dir.resolve("secret.txt"), "TOP-SECRET");

        HttpServer server = new HttpServer(0, root, 8, 1000);   // port 0 = any free port
        Thread t = new Thread(server::run);
        t.start();
        int port = server.port();

        String home = get(port, "/");
        check("200 for /", home.startsWith("HTTP/1.1 200 OK") && home.endsWith("<h1>home</h1>"));
        check("content length", home.contains("Content-Length: 13\r\n"));
        check("url decoding", get(port, "/a%20b.txt?x=1").endsWith("space"));
        check("404", get(port, "/missing").startsWith("HTTP/1.1 404"));
        check("400", send(port, "hello\r\n\r\n").startsWith("HTTP/1.1 400"));
        check("405", send(port, "POST / HTTP/1.1\r\n\r\n").startsWith("HTTP/1.1 405"));
        check("HEAD has no body", send(port, "HEAD / HTTP/1.1\r\n\r\n").endsWith("\r\n\r\n"));
        check("path traversal blocked", !get(port, "/../secret.txt").contains("TOP-SECRET"));
        check("encoded traversal blocked", !get(port, "/%2e%2e/secret.txt").contains("TOP-SECRET"));

        Files.writeString(root.resolve("index.html"), "changed");
        Files.setLastModifiedTime(root.resolve("index.html"),
                java.nio.file.attribute.FileTime.fromMillis(System.currentTimeMillis() + 5000));
        check("changed file is reloaded", get(port, "/").endsWith("changed"));

        // 20 clients in parallel, 100 requests each
        AtomicInteger ok = new AtomicInteger();
        Thread[] clients = new Thread[20];
        long start = System.nanoTime();
        for (int i = 0; i < clients.length; i++) {
            clients[i] = new Thread(() -> {
                for (int j = 0; j < 100; j++) {
                    try {
                        if (get(port, "/").endsWith("changed")) ok.incrementAndGet();
                    } catch (IOException e) { System.out.println(e); }
                }
            });
            clients[i].start();
        }
        for (Thread c : clients) c.join();
        long ms = (System.nanoTime() - start) / 1_000_000;
        check("2000 concurrent requests", ok.get() == 2000);
        System.out.println("load test: " + ok.get() + "/2000 ok in " + ms + " ms");

        server.stop();
        t.join();
    }

    public static void main(String[] args) throws Exception {
        testCache();
        testPool();
        testServer();
        System.out.println(checks + " checks, " + failed + " failed");
        System.exit(failed == 0 ? 0 : 1);
    }
}
