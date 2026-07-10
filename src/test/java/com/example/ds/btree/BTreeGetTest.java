package com.example.ds.btree;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.example.ds.btree.node.InternalNode;
import com.example.ds.btree.node.LeafNode;
import com.example.ds.btree.page.Header;
import com.example.ds.btree.page.InMemoryPageStore;
import com.example.ds.btree.serde.NodeCodec;
import java.nio.ByteOrder;
import java.util.List;
import org.junit.jupiter.api.Test;

class BTreeGetTest {
  private final BTreeOptions options = new BTreeOptions(256, ByteOrder.BIG_ENDIAN, 0);
  private final NodeCodec nodeCodec = new NodeCodec();

  @Test
  void emptyRootReturnsNull() {
    try (InMemoryPageStore pageStore = new InMemoryPageStore(options);
        BTreeStore store = new BTreeStore(pageStore, options)) {
      assertThat(store.get(bytes("missing"))).isNull();
    }
  }

  @Test
  void readsFromSingleLeafRoot() {
    try (InMemoryPageStore pageStore = new InMemoryPageStore(options)) {
      writeLeaf(
          pageStore,
          1,
          List.of(bytes("ant"), bytes("bee"), bytes("cat")),
          List.of(bytes("A"), bytes("B"), bytes("C")));

      try (BTreeStore store = new BTreeStore(pageStore, options)) {
        assertThat(store.get(bytes("ant"))).isEqualTo(bytes("A"));
        assertThat(store.get(bytes("bee"))).isEqualTo(bytes("B"));
        assertThat(store.get(bytes("cat"))).isEqualTo(bytes("C"));
        assertThat(store.get(bytes("dog"))).isNull();
      }
    }
  }

  @Test
  void traversesInternalRootWithMultipleLeaves() {
    try (InMemoryPageStore pageStore = new InMemoryPageStore(options)) {
      pageStore.ensurePageCount(5);
      pageStore.writeHeader(new Header(3, options.nullPageId(), 5, options.pageSize()));

      writeLeaf(pageStore, 1, List.of(bytes("ant"), bytes("bee")), List.of(bytes("A"), bytes("B")));
      writeLeaf(pageStore, 2, List.of(bytes("cat"), bytes("dog")), List.of(bytes("C"), bytes("D")));
      writeLeaf(pageStore, 4, List.of(bytes("fox"), bytes("yak")), List.of(bytes("F"), bytes("Y")));
      writeInternal(pageStore, 3, List.of(bytes("cat"), bytes("fox")), List.of(1L, 2L, 4L));

      try (BTreeStore store = new BTreeStore(pageStore, options)) {
        assertThat(store.get(bytes("ant"))).isEqualTo(bytes("A"));
        assertThat(store.get(bytes("bee"))).isEqualTo(bytes("B"));
        assertThat(store.get(bytes("cat"))).isEqualTo(bytes("C"));
        assertThat(store.get(bytes("dog"))).isEqualTo(bytes("D"));
        assertThat(store.get(bytes("fox"))).isEqualTo(bytes("F"));
        assertThat(store.get(bytes("yak"))).isEqualTo(bytes("Y"));
        assertThat(store.get(bytes("cow"))).isNull();
        assertThat(store.get(bytes("zzz"))).isNull();
      }
    }
  }

  @Test
  void returnedValueIsDefensiveCopy() {
    try (InMemoryPageStore pageStore = new InMemoryPageStore(options)) {
      writeLeaf(pageStore, 1, List.of(bytes("key")), List.of(bytes("value")));

      try (BTreeStore store = new BTreeStore(pageStore, options)) {
        byte[] first = store.get(bytes("key"));
        first[0] = 'X';

        assertThat(store.get(bytes("key"))).isEqualTo(bytes("value"));
      }
    }
  }

  @Test
  void rejectsNullKey() {
    try (InMemoryPageStore pageStore = new InMemoryPageStore(options);
        BTreeStore store = new BTreeStore(pageStore, options)) {
      assertThrows(NullPointerException.class, () -> store.get(null));
    }
  }

  private void writeLeaf(
      InMemoryPageStore pageStore, long pageId, List<byte[]> keys, List<byte[]> values) {
    pageStore.writePage(pageId, nodeCodec.encode(new LeafNode(pageId, keys, values), options));
  }

  private void writeInternal(
      InMemoryPageStore pageStore, long pageId, List<byte[]> keys, List<Long> childPageIds) {
    pageStore.writePage(
        pageId, nodeCodec.encode(new InternalNode(pageId, keys, childPageIds), options));
  }

  private static byte[] bytes(String value) {
    return value.getBytes(java.nio.charset.StandardCharsets.UTF_8);
  }
}
