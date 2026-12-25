import java.util.HashMap;
import java.util.Map;

/**
 * Least-recently-used cache. The HashMap finds a node in O(1), and the doubly
 * linked list keeps usage order so the oldest entry can be removed in O(1).
 */
public class LruCache<K, V> {
    private static class Node<K, V> {
        K key;
        V value;
        Node<K, V> prev, next;
    }

    private final int capacity;
    private final Map<K, Node<K, V>> map = new HashMap<>();
    private final Node<K, V> head = new Node<>();   // head.next = most recently used
    private final Node<K, V> tail = new Node<>();   // tail.prev = least recently used

    public LruCache(int capacity) {
        if (capacity < 1) throw new IllegalArgumentException("capacity must be at least 1");
        this.capacity = capacity;
        head.next = tail;
        tail.prev = head;
    }

    public synchronized V get(K key) {
        Node<K, V> node = map.get(key);
        if (node == null) return null;
        unlink(node);
        addFirst(node);
        return node.value;
    }

    public synchronized void put(K key, V value) {
        Node<K, V> node = map.get(key);
        if (node != null) {
            unlink(node);
        } else {
            if (map.size() == capacity) {
                map.remove(tail.prev.key);
                unlink(tail.prev);
            }
            node = new Node<>();
            node.key = key;
            map.put(key, node);
        }
        node.value = value;
        addFirst(node);
    }

    private void unlink(Node<K, V> n) {
        n.prev.next = n.next;
        n.next.prev = n.prev;
    }

    private void addFirst(Node<K, V> n) {
        n.next = head.next;
        n.prev = head;
        head.next.prev = n;
        head.next = n;
    }
}
