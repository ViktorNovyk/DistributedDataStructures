package com.example.ds.btree;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.example.ds.btree.page.Header;
import com.example.ds.btree.page.InMemoryPageStore;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

class BTreeSimplePutTest {
  private final BTreeOptions options = new BTreeOptions(256, ByteOrder.BIG_ENDIAN, 0);

  @Test
  void insertsOneKey() {
    try (InMemoryPageStore pageStore = new InMemoryPageStore(options);
        BTreeStore store = new BTreeStore(pageStore, options)) {
      store.put(bytes("cat"), bytes("C"));

      assertThat(store.get(bytes("cat"))).isEqualTo(bytes("C"));
      assertThat(store.get(bytes("dog"))).isNull();
    }
  }

  @Test
  void insertsManyKeysThatFitInOneLeaf() {
    try (InMemoryPageStore pageStore = new InMemoryPageStore(options);
        BTreeStore store = new BTreeStore(pageStore, options)) {
      store.put(bytes("ant"), bytes("A"));
      store.put(bytes("bee"), bytes("B"));
      store.put(bytes("cat"), bytes("C"));
      store.put(bytes("dog"), bytes("D"));

      assertThat(store.get(bytes("ant"))).isEqualTo(bytes("A"));
      assertThat(store.get(bytes("bee"))).isEqualTo(bytes("B"));
      assertThat(store.get(bytes("cat"))).isEqualTo(bytes("C"));
      assertThat(store.get(bytes("dog"))).isEqualTo(bytes("D"));
    }
  }

  @Test
  void insertsInReverseOrderAndStillFindsValues() {
    try (InMemoryPageStore pageStore = new InMemoryPageStore(options);
        BTreeStore store = new BTreeStore(pageStore, options)) {
      store.put(bytes("dog"), bytes("D"));
      store.put(bytes("cat"), bytes("C"));
      store.put(bytes("bee"), bytes("B"));
      store.put(bytes("ant"), bytes("A"));

      assertThat(store.get(bytes("ant"))).isEqualTo(bytes("A"));
      assertThat(store.get(bytes("bee"))).isEqualTo(bytes("B"));
      assertThat(store.get(bytes("cat"))).isEqualTo(bytes("C"));
      assertThat(store.get(bytes("dog"))).isEqualTo(bytes("D"));
    }
  }

  @Test
  void upsertReplacesExistingValue() {
    try (InMemoryPageStore pageStore = new InMemoryPageStore(options);
        BTreeStore store = new BTreeStore(pageStore, options)) {
      store.put(bytes("cat"), bytes("old"));
      store.put(bytes("cat"), bytes("new"));

      assertThat(store.get(bytes("cat"))).isEqualTo(bytes("new"));
    }
  }

  @Test
  void putDefensivelyCopiesInputs() {
    try (InMemoryPageStore pageStore = new InMemoryPageStore(options);
        BTreeStore store = new BTreeStore(pageStore, options)) {
      byte[] key = bytes("cat");
      byte[] value = bytes("C");

      store.put(key, value);
      key[0] = 'b';
      value[0] = 'X';

      assertThat(store.get(bytes("cat"))).isEqualTo(bytes("C"));
      assertThat(store.get(bytes("bat"))).isNull();
    }
  }

  @Test
  void putPublishesNewRootPage() {
    try (InMemoryPageStore pageStore = new InMemoryPageStore(options);
        BTreeStore store = new BTreeStore(pageStore, options)) {
      Header before = pageStore.readHeader();

      store.put(bytes("cat"), bytes("C"));

      Header after = pageStore.readHeader();
      assertThat(after.rootPageId()).isNotEqualTo(before.rootPageId());
      assertThat(after.rootPageId()).isEqualTo(2);
      assertThat(after.filePageCount()).isEqualTo(4);
      assertThat(pageStore.pageCount()).isEqualTo(4);
    }
  }

  @Test
  void rejectsNullKeyOrValue() {
    try (InMemoryPageStore pageStore = new InMemoryPageStore(options);
        BTreeStore store = new BTreeStore(pageStore, options)) {
      assertThrows(NullPointerException.class, () -> store.put(null, bytes("value")));
      assertThrows(NullPointerException.class, () -> store.put(bytes("key"), null));
    }
  }

  @Test
  void splitsRootLeafWhenUpdateExceedsOnePage() {
    BTreeOptions smallOptions = new BTreeOptions(128, ByteOrder.BIG_ENDIAN, 0);
    try (InMemoryPageStore pageStore = new InMemoryPageStore(smallOptions);
        BTreeStore store = new BTreeStore(pageStore, smallOptions)) {
      store.put(bytes("a"), repeatedBytes(40));
      store.put(bytes("b"), repeatedBytes(40));
      store.put(bytes("c"), repeatedBytes(40));

      assertThat(store.get(bytes("a"))).isEqualTo(repeatedBytes(40));
      assertThat(store.get(bytes("b"))).isEqualTo(repeatedBytes(40));
      assertThat(store.get(bytes("c"))).isEqualTo(repeatedBytes(40));

      Header header = pageStore.readHeader();
      assertThat(header.rootPageId()).isEqualTo(5);
      assertThat(header.filePageCount()).isEqualTo(6);
    }
  }

  private static byte[] bytes(String value) {
    return value.getBytes(StandardCharsets.UTF_8);
  }

  private static byte[] repeatedBytes(int count) {
    byte[] bytes = new byte[count];
    for (int i = 0; i < bytes.length; i++) {
      bytes[i] = (byte) i;
    }
    return bytes;
  }
}
