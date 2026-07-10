package com.example.ds.btree;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.ds.btree.page.MMapPageStore;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class BTreePersistenceTest {
  @TempDir Path tempDir;

  @Test
  void persistsInsertedDataAfterCloseAndReopen() {
    BTreeOptions options = new BTreeOptions(512, ByteOrder.BIG_ENDIAN, 0);
    Path path = tempDir.resolve("btree.db");

    try (BTreeStore store = new BTreeStore(new MMapPageStore(path, options), options)) {
      store.put(bytes("ant"), bytes("A"));
      store.put(bytes("bee"), bytes("B"));
      store.put(bytes("cat"), bytes("C"));
    }

    try (BTreeStore reopened = new BTreeStore(new MMapPageStore(path, options), options)) {
      assertThat(reopened.get(bytes("ant"))).isEqualTo(bytes("A"));
      assertThat(reopened.get(bytes("bee"))).isEqualTo(bytes("B"));
      assertThat(reopened.get(bytes("cat"))).isEqualTo(bytes("C"));
      assertThat(reopened.get(bytes("dog"))).isNull();
    }
  }

  @Test
  void reopensAfterLeafSplits() {
    BTreeOptions options = new BTreeOptions(128, ByteOrder.BIG_ENDIAN, 0);
    Path path = tempDir.resolve("btree.db");

    try (BTreeStore store = new BTreeStore(new MMapPageStore(path, options), options)) {
      store.put(bytes("a"), repeatedBytes(40, 1));
      store.put(bytes("b"), repeatedBytes(40, 2));
      store.put(bytes("c"), repeatedBytes(40, 3));
    }

    try (BTreeStore reopened = new BTreeStore(new MMapPageStore(path, options), options)) {
      assertThat(reopened.get(bytes("a"))).isEqualTo(repeatedBytes(40, 1));
      assertThat(reopened.get(bytes("b"))).isEqualTo(repeatedBytes(40, 2));
      assertThat(reopened.get(bytes("c"))).isEqualTo(repeatedBytes(40, 3));
    }
  }

  @Test
  void reopensAfterInternalSplits() {
    BTreeOptions options = new BTreeOptions(128, ByteOrder.BIG_ENDIAN, 0);
    Path path = tempDir.resolve("btree.db");

    try (BTreeStore store = new BTreeStore(new MMapPageStore(path, options), options)) {
      for (int i = 0; i < 20; i++) {
        store.put(key(i), value(i));
      }
    }

    try (BTreeStore reopened = new BTreeStore(new MMapPageStore(path, options), options)) {
      for (int i = 0; i < 20; i++) {
        assertThat(reopened.get(key(i))).isEqualTo(value(i));
      }
    }
  }

  @Test
  void reopensAfterUpserts() {
    BTreeOptions options = new BTreeOptions(256, ByteOrder.BIG_ENDIAN, 0);
    Path path = tempDir.resolve("btree.db");

    try (BTreeStore store = new BTreeStore(new MMapPageStore(path, options), options)) {
      store.put(bytes("key"), bytes("old"));
      store.put(bytes("key"), bytes("new"));
    }

    try (BTreeStore reopened = new BTreeStore(new MMapPageStore(path, options), options)) {
      assertThat(reopened.get(bytes("key"))).isEqualTo(bytes("new"));
    }
  }

  @Test
  void fileSizeIsPageAligned() throws Exception {
    BTreeOptions options = new BTreeOptions(256, ByteOrder.BIG_ENDIAN, 0);
    Path path = tempDir.resolve("btree.db");

    try (BTreeStore store = new BTreeStore(new MMapPageStore(path, options), options)) {
      for (int i = 0; i < 10; i++) {
        store.put(key(i), value(i));
      }
    }

    assertThat(Files.size(path) % options.pageSize()).isZero();
  }

  private static byte[] key(int number) {
    return bytes("k%02d".formatted(number));
  }

  private static byte[] value(int number) {
    byte[] value = new byte[40];
    Arrays.fill(value, (byte) number);
    return value;
  }

  private static byte[] repeatedBytes(int count, int value) {
    byte[] bytes = new byte[count];
    Arrays.fill(bytes, (byte) value);
    return bytes;
  }

  private static byte[] bytes(String value) {
    return value.getBytes(StandardCharsets.UTF_8);
  }
}
