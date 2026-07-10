package com.example.ds.btree;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

import com.example.ds.btree.node.InternalNode;
import com.example.ds.btree.node.LeafNode;
import com.example.ds.btree.page.Header;
import com.example.ds.btree.page.InMemoryPageStore;
import com.example.ds.btree.serde.NodeCodec;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import org.junit.jupiter.api.Test;

class BTreeInternalInsertTest {
  private final BTreeOptions options = new BTreeOptions(128, ByteOrder.BIG_ENDIAN, 0);
  private final NodeCodec nodeCodec = new NodeCodec();

  @Test
  void insertsIntoLeafUnderInternalRoot() {
    try (InMemoryPageStore pageStore = new InMemoryPageStore(options);
        BTreeStore store = new BTreeStore(pageStore, options)) {
      createInternalRoot(store);

      store.put(bytes("aa"), repeatedBytes(6, 9));

      assertThat(store.get(bytes("a"))).isEqualTo(repeatedBytes(40, 1));
      assertThat(store.get(bytes("aa"))).isEqualTo(repeatedBytes(6, 9));
      assertThat(store.get(bytes("b"))).isEqualTo(repeatedBytes(40, 2));
      assertThat(store.get(bytes("c"))).isEqualTo(repeatedBytes(40, 3));
    }
  }

  @Test
  void upsertInsideNonRootLeaf() {
    try (InMemoryPageStore pageStore = new InMemoryPageStore(options);
        BTreeStore store = new BTreeStore(pageStore, options)) {
      createInternalRoot(store);

      store.put(bytes("a"), repeatedBytes(40, 7));

      assertThat(store.get(bytes("a"))).isEqualTo(repeatedBytes(40, 7));
      assertThat(store.get(bytes("b"))).isEqualTo(repeatedBytes(40, 2));
      assertThat(store.get(bytes("c"))).isEqualTo(repeatedBytes(40, 3));
    }
  }

  @Test
  void untouchedSiblingLeafIsReusedByReference() {
    try (InMemoryPageStore pageStore = new InMemoryPageStore(options);
        BTreeStore store = new BTreeStore(pageStore, options)) {
      createInternalRoot(store);
      Header before = pageStore.readHeader();
      InternalNode rootBefore =
          assertInstanceOf(
              InternalNode.class,
              nodeCodec.decode(pageStore.readPage(before.rootPageId()), options, before.rootPageId()));
      long untouchedRightSibling = rootBefore.childPageIds().get(1);

      store.put(bytes("a"), repeatedBytes(40, 7));

      Header after = pageStore.readHeader();
      InternalNode rootAfter =
          assertInstanceOf(
              InternalNode.class,
              nodeCodec.decode(pageStore.readPage(after.rootPageId()), options, after.rootPageId()));

      assertThat(rootAfter.childPageIds().get(1)).isEqualTo(untouchedRightSibling);
      assertThat(rootAfter.childPageIds().get(0)).isNotEqualTo(rootBefore.childPageIds().get(0));
    }
  }

  @Test
  void childLeafSplitAddsSeparatorToCopiedInternalRoot() {
    try (InMemoryPageStore pageStore = new InMemoryPageStore(options);
        BTreeStore store = new BTreeStore(pageStore, options)) {
      createInternalRoot(store);

      store.put(bytes("d"), repeatedBytes(40, 4));

      assertThat(store.get(bytes("a"))).isEqualTo(repeatedBytes(40, 1));
      assertThat(store.get(bytes("b"))).isEqualTo(repeatedBytes(40, 2));
      assertThat(store.get(bytes("c"))).isEqualTo(repeatedBytes(40, 3));
      assertThat(store.get(bytes("d"))).isEqualTo(repeatedBytes(40, 4));

      Header header = pageStore.readHeader();
      InternalNode root =
          assertInstanceOf(
              InternalNode.class,
              nodeCodec.decode(pageStore.readPage(header.rootPageId()), options, header.rootPageId()));

      assertThat(root.keys()).containsExactly(bytes("b"), bytes("c"));
      assertThat(root.childPageIds()).hasSize(3);

      LeafNode middle =
          assertInstanceOf(
              LeafNode.class,
              nodeCodec.decode(pageStore.readPage(root.childPageIds().get(1)), options));
      LeafNode right =
          assertInstanceOf(
              LeafNode.class,
              nodeCodec.decode(pageStore.readPage(root.childPageIds().get(2)), options));

      assertThat(middle.keys()).containsExactly(bytes("b"));
      assertThat(right.keys()).containsExactly(bytes("c"), bytes("d"));
    }
  }

  private static void createInternalRoot(BTreeStore store) {
    store.put(bytes("a"), repeatedBytes(40, 1));
    store.put(bytes("b"), repeatedBytes(40, 2));
    store.put(bytes("c"), repeatedBytes(40, 3));
  }

  private static byte[] bytes(String value) {
    return value.getBytes(StandardCharsets.UTF_8);
  }

  private static byte[] repeatedBytes(int count, int value) {
    byte[] bytes = new byte[count];
    Arrays.fill(bytes, (byte) value);
    return bytes;
  }
}
