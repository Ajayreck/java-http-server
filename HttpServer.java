import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

/** Static-file HTTP/1.1 server built directly on TCP sockets. One request per connection. */
public class HttpServer {
    private static final int MAX_HEADER_BYTES = 8192;
    private static final int TIMEOUT_MS = 5000;
    private static final long MAX_CACHED_FILE = 1024 * 1024;

    private static class CachedFile {
        final byte[] data;
        final long modified;
        CachedFile(byte[] data, long modified) { this.data = data; this.modified = modified; }
    }

    private final Path root;
    private final ServerSocket serverSocket;
    private final ThreadPool pool;
    private final LruCache<Path, CachedFile> cache = new LruCache<>(100);

    public HttpServer(int port, Path root, int threads, int queueSize) throws IOException {
        this.root = root.toRealPath();
        // Listens on this computer only (127.0.0.1), not on the network.
        this.serverSocket = new ServerSocket(port, 128, InetAddress.getLoopbackAddress());
        this.pool = new ThreadPool(threads, queueSize);
    }

    public int port() { return serverSocket.getLocalPort(); }

    /** Accept loop: this thread only accepts, the workers do the slow part. */
    public void run() {
        while (!serverSocket.isClosed()) {
            try {
                Socket client = serverSocket.accept();
                client.setSoTimeout(TIMEOUT_MS);      // a silent client cannot hold a worker forever
                if (!pool.submit(() -> handle(client))) {
                    try (Socket c = client) {
                        sendText(c.getOutputStream(), 503, "Service Unavailable", true);
                    }
                }
            } catch (IOException e) {
                if (!serverSocket.isClosed()) System.err.println("accept: " + e.getMessage());
            }
        }
    }

    public void stop() throws IOException, InterruptedException {
        serverSocket.close();                         // makes accept() throw, which ends run()
        pool.shutdown();
    }

    private void handle(Socket client) {
        try (Socket c = client) {
            OutputStream out = c.getOutputStream();
            String headers = readHeaders(new BufferedInputStream(c.getInputStream()));
            if (headers == null) { sendText(out, 400, "Bad Request", true); return; }

            // Request line looks like: GET /index.html HTTP/1.1
            String[] parts = headers.split("\r\n", 2)[0].split(" ");
            if (parts.length != 3 || !parts[2].startsWith("HTTP/1.")) {
                sendText(out, 400, "Bad Request", true);
                return;
            }
            boolean head = parts[0].equals("HEAD");
            if (!head && !parts[0].equals("GET")) {
                sendText(out, 405, "Method Not Allowed", true);
                return;
            }
            serveFile(out, parts[1], !head);
        } catch (IOException e) {
            // Client disconnected or timed out. Nothing useful can be sent.
        }
    }

    /** Reads up to the blank line that ends the headers. Null if too long or cut off. */
    private static String readHeaders(InputStream in) throws IOException {
        StringBuilder sb = new StringBuilder();
        int b;
        while (sb.length() < MAX_HEADER_BYTES && (b = in.read()) != -1) {
            sb.append((char) b);
            int n = sb.length();
            if (b == '\n' && n >= 4 && sb.substring(n - 4).equals("\r\n\r\n")) return sb.toString();
        }
        return null;
    }

    private void serveFile(OutputStream out, String target, boolean withBody) throws IOException {
        Path file;
        try {
            String path = new URI(target).getPath();  // drops ?query and decodes %20
            if (path == null || !path.startsWith("/")) throw new IllegalArgumentException();
            file = root.resolve(path.substring(1)).normalize();
        } catch (URISyntaxException | IllegalArgumentException e) {
            sendText(out, 400, "Bad Request", withBody);
            return;
        }
        if (Files.isDirectory(file)) file = file.resolve("index.html");
        if (!Files.isRegularFile(file)) { sendText(out, 404, "Not Found", withBody); return; }

        // Security: after resolving ".." and symlinks the file must still be inside root.
        file = file.toRealPath();
        if (!file.startsWith(root)) { sendText(out, 404, "Not Found", withBody); return; }

        send(out, 200, "OK", contentType(file.toString()), readFile(file), withBody);
    }

    private byte[] readFile(Path file) throws IOException {
        long modified = Files.getLastModifiedTime(file).toMillis();
        CachedFile hit = cache.get(file);
        if (hit != null && hit.modified == modified) return hit.data;

        byte[] data = Files.readAllBytes(file);
        if (data.length <= MAX_CACHED_FILE) cache.put(file, new CachedFile(data, modified));
        return data;
    }

    private static String contentType(String name) {
        if (name.endsWith(".html")) return "text/html; charset=utf-8";
        if (name.endsWith(".css"))  return "text/css";
        if (name.endsWith(".js"))   return "text/javascript";
        if (name.endsWith(".txt"))  return "text/plain; charset=utf-8";
        if (name.endsWith(".png"))  return "image/png";
        if (name.endsWith(".jpg"))  return "image/jpeg";
        return "application/octet-stream";
    }

    private static void sendText(OutputStream out, int code, String reason, boolean withBody) throws IOException {
        byte[] body = (code + " " + reason + "\n").getBytes(StandardCharsets.UTF_8);
        send(out, code, reason, "text/plain; charset=utf-8", body, withBody);
    }

    private static void send(OutputStream out, int code, String reason, String type,
                             byte[] body, boolean withBody) throws IOException {
        String header = "HTTP/1.1 " + code + " " + reason + "\r\n"
                + "Content-Type: " + type + "\r\n"
                + "Content-Length: " + body.length + "\r\n"
                + (code == 405 ? "Allow: GET, HEAD\r\n" : "")
                + "Connection: close\r\n\r\n";
        out.write(header.getBytes(StandardCharsets.US_ASCII));
        if (withBody) out.write(body);
        out.flush();
    }

    public static void main(String[] args) throws IOException {
        int port = args.length > 0 ? Integer.parseInt(args[0]) : 8080;
        Path root = Paths.get(args.length > 1 ? args[1] : "www");
        HttpServer server = new HttpServer(port, root, 8, 100);
        System.out.println("Serving " + root + " at http://localhost:" + server.port());
        server.run();
    }
}
