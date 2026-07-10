package com.example.ds.btree;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

import com.example.ds.btree.node.InternalNode;
import com.example.ds.btree.node.Node;
import com.example.ds.btree.page.Header;
import com.example.ds.btree.page.InMemoryPageStore;
import com.example.ds.btree.serde.NodeCodec;
import com.example.ds.btree.serde.SizeEstimator;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import org.junit.jupiter.api.Test;

class BTreeInternalSplitTest {
  private final BTreeOptions options = new BTreeOptions(128, ByteOrder.BIG_ENDIAN, 0);
  private final NodeCodec nodeCodec = new NodeCodec();
  private final SizeEstimator sizeEstimator = new SizeEstimator();

  @Test
  void internalSplitGrowsTreeToThreeLevels() {
    try (InMemoryPageStore pageStore = new InMemoryPageStore(options);
        BTreeStore store = new BTreeStore(pageStore, options)) {
      insertMany(store, 20);

      Header header = pageStore.readHeader();
      InternalNode root =
          assertInstanceOf(
              InternalNode.class,
              nodeCodec.decode(pageStore.readPage(header.rootPageId()), options, header.rootPageId()));

      Node firstChild = nodeCodec.decode(pageStore.readPage(root.childPageIds().getFirst()), options);
      assertInstanceOf(InternalNode.class, firstChild);
    }
  }

  @Test
  void allKeysRemainReadableAfterInternalSplit() {
    try (InMemoryPageStore pageStore = new InMemoryPageStore(options);
        BTreeStore store = new BTreeStore(pageStore, options)) {
      insertMany(store, 20);

      for (int i = 0; i < 20; i++) {
        assertThat(store.get(key(i))).isEqualTo(value(i));
      }
      assertThat(store.get(bytes("k99"))).isNull();
    }
  }

  @Test
  void randomInsertOrderWorksAcrossInternalSplit() {
    int[] order = {9, 2, 15, 0, 18, 5, 12, 1, 7, 14, 3, 19, 8, 11, 4, 17, 6, 13, 10, 16};
    try (InMemoryPageStore pageStore = new InMemoryPageStore(options);
        BTreeStore store = new BTreeStore(pageStore, options)) {
      for (int key : order) {
        store.put(key(key), value(key));
      }

      for (int i = 0; i < 20; i++) {
        assertThat(store.get(key(i))).isEqualTo(value(i));
      }
    }
  }

  @Test
  void reachableInternalPagesFitConfiguredPageSizeAfterSplit() {
    try (InMemoryPageStore pageStore = new InMemoryPageStore(options);
        BTreeStore store = new BTreeStore(pageStore, options)) {
      insertMany(store, 20);

      Header header = pageStore.readHeader();
      InternalNode root =
          assertInstanceOf(
              InternalNode.class,
              nodeCodec.decode(pageStore.readPage(header.rootPageId()), options, header.rootPageId()));

      assertThat(sizeEstimator.fits(root, options.pageSize())).isTrue();
      for (long childPageId : root.childPageIds()) {
        Node child = nodeCodec.decode(pageStore.readPage(childPageId), options, childPageId);
        assertThat(sizeEstimator.fits(child, options.pageSize())).isTrue();
      }
    }
  }

  private static void insertMany(BTreeStore store, int count) {
    for (int i = 0; i < count; i++) {
      store.put(key(i), value(i));
    }
  }

  private static byte[] key(int number) {
    return bytes("k%02d".formatted(number));
  }

  private static byte[] value(int number) {
    byte[] bytes = new byte[40];
    Arrays.fill(bytes, (byte) number);
    return bytes;
  }

  private static byte[] bytes(String value) {
    return value.getBytes(StandardCharsets.UTF_8);
  }
}
