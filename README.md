# Multithreaded HTTP Server (Java)

A static-file HTTP/1.1 server built directly on TCP sockets, without any framework.
The thread pool and the LRU cache are written from scratch.

## How it works

1. The main thread accepts TCP connections and puts them in a bounded queue.
2. Eight worker threads take connections from the queue (`ThreadPool.java`, using `wait`/`notify`).
3. A worker parses the request and returns the file, from memory if it is cached (`LruCache.java`).
4. If the queue is full, the server answers `503` instead of running out of memory.

## Features

- `GET` and `HEAD`, with 200, 400, 404, 405 and 503 responses
- LRU file cache with O(1) lookup and eviction; changed files are reloaded
- Blocks path traversal such as `/../secret.txt`
- Limits on header size and on time spent waiting for a silent client

## Build and run (Java 11 or newer)

```
javac *.java
java HttpServer 8080 www
```

Open http://localhost:8080. Run the tests with `java ServerTest`.

## Limitations

- One request per connection (no keep-alive) and no HTTPS.
- It listens on localhost only and is a learning project, not a production server.
