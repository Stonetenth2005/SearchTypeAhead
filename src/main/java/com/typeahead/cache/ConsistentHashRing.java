package com.typeahead.cache;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Collection;
import java.util.SortedMap;
import java.util.TreeMap;

/**
 * Consistent hash ring with virtual nodes.
 *
 * <p>Each physical node is placed at {@code vnodes} positions on a 64-bit ring
 * (hash of "node#i"). To find the owner of a key we hash the key and walk
 * clockwise to the next vnode. Virtual nodes smooth out the distribution so no
 * single physical node owns a disproportionate arc, and adding/removing a node
 * only remaps the keys in the arcs that node owned.
 *
 * <p>Pure logic — no Redis, no Spring — so it is trivially unit-testable.
 */
public final class ConsistentHashRing {

    private final TreeMap<Long, String> ring = new TreeMap<>();

    public ConsistentHashRing(Collection<String> nodes, int vnodes) {
        if (nodes == null || nodes.isEmpty()) {
            throw new IllegalArgumentException("ring needs at least one node");
        }
        for (String node : nodes) {
            for (int i = 0; i < vnodes; i++) {
                ring.put(hash(node + "#" + i), node);
            }
        }
    }

    /** Returns the node id that owns the given key. */
    public String getNode(String key) {
        if (ring.isEmpty()) {
            throw new IllegalStateException("empty ring");
        }
        long h = hash(key);
        SortedMap<Long, String> tail = ring.tailMap(h);
        Long slot = tail.isEmpty() ? ring.firstKey() : tail.firstKey();
        return ring.get(slot);
    }

    /** 64 bits from the first 8 bytes of an MD5 digest. MD5 is fine here — we
     *  only need uniform distribution, not cryptographic strength. */
    static long hash(String value) {
        try {
            MessageDigest md = MessageDigest.getInstance("MD5");
            byte[] d = md.digest(value.getBytes(StandardCharsets.UTF_8));
            long h = 0;
            for (int i = 0; i < 8; i++) {
                h = (h << 8) | (d[i] & 0xffL);
            }
            return h;
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("MD5 unavailable", e);
        }
    }
}
