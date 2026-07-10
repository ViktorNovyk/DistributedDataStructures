package com.example.ds.btree.debug;

import com.example.ds.btree.BTreeOptions;
import com.example.ds.btree.BTreePreconditions;
import com.example.ds.btree.BTreeStore;
import com.example.ds.btree.page.MMapPageStore;
import jakarta.annotation.PreDestroy;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;

@Service
public class BTreeDebugService {
  private final BTreeOptions options;
  private final MMapPageStore pageStore;
  private final BTreeStore store;
  private final BTreeInspector inspector;

  public BTreeDebugService(
      @Value("${btree.debug.path:target/btree-debug.db}") String path,
      @Value("${btree.debug.page-size:512}") int pageSize) {
    this.options = new BTreeOptions(pageSize, ByteOrder.BIG_ENDIAN, 0);
    this.pageStore = new MMapPageStore(Path.of(path), options);
    this.store = new BTreeStore(pageStore, options);
    this.inspector = new BTreeInspector(pageStore, options);
  }

  public synchronized void put(String key, String value) {
    BTreePreconditions.requireNonNull(key, "key must not be null");
    BTreePreconditions.requireNonNull(value, "value must not be null");
    store.put(bytes(key), bytes(value));
    pageStore.force();
  }

  public synchronized String get(String key) {
    BTreePreconditions.requireNonNull(key, "key must not be null");
    byte[] value = store.get(bytes(key));
    return value == null ? null : new String(value, StandardCharsets.UTF_8);
  }

  public synchronized BTreeSnapshot snapshot() {
    return inspector.inspect();
  }

  @PreDestroy
  public void close() {
    store.close();
  }

  private static byte[] bytes(String value) {
    return value.getBytes(StandardCharsets.UTF_8);
  }
}
