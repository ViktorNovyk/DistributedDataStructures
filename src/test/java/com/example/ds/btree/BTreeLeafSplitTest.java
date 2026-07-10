package com.example.ds.btree;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

import com.example.ds.btree.node.InternalNode;
import com.example.ds.btree.node.LeafNode;
import com.example.ds.btree.node.Node;
import com.example.ds.btree.page.Header;
import com.example.ds.btree.page.InMemoryPageStore;
import com.example.ds.btree.page.PageAllocator;
import com.example.ds.btree.serde.NodeCodec;
import com.example.ds.btree.serde.SizeEstimator;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

class BTreeLeafSplitTest {
  private final BTreeOptions options = new BTreeOptions(128, ByteOrder.BIG_ENDIAN, 0);
  private final NodeCodec nodeCodec = new NodeCodec();
  private final SizeEstimator sizeEstimator = new SizeEstimator();

  @Test
  void leafSplitCreatesInternalRootWithTwoLeafChildren() {
    try (InMemoryPageStore pageStore = new InMemoryPageStore(options);
        BTreeStore store = new BTreeStore(pageStore, options)) {
      store.put(bytes("a"), repeatedBytes(40, 1));
      store.put(bytes("b"), repeatedBytes(40, 2));
      store.put(bytes("c"), repeatedBytes(40, 3));

      Header header = pageStore.readHeader();
      Node root = nodeCodec.decode(pageStore.readPage(header.rootPageId()), options, header.rootPageId());

      InternalNode internalRoot = assertInstanceOf(InternalNode.class, root);
      assertThat(internalRoot.keys()).containsExactly(bytes("b"));
      assertThat(internalRoot.childPageIds()).hasSize(2);

      LeafNode left =
          assertInstanceOf(
              LeafNode.class,
              nodeCodec.decode(
                  pageStore.readPage(internalRoot.childPageIds().get(0)),
                  options,
                  internalRoot.childPageIds().get(0)));
      LeafNode right =
          assertInstanceOf(
              LeafNode.class,
              nodeCodec.decode(
                  pageStore.readPage(internalRoot.childPageIds().get(1)),
                  options,
                  internalRoot.childPageIds().get(1)));

      assertThat(left.keys()).containsExactly(bytes("a"));
      assertThat(right.keys()).containsExactly(bytes("b"), bytes("c"));
    }
  }

  @Test
  void allInsertedKeysRemainReadableAfterLeafSplit() {
    try (InMemoryPageStore pageStore = new InMemoryPageStore(options);
        BTreeStore store = new BTreeStore(pageStore, options)) {
      store.put(bytes("a"), repeatedBytes(40, 1));
      store.put(bytes("b"), repeatedBytes(40, 2));
      store.put(bytes("c"), repeatedBytes(40, 3));

      assertThat(store.get(bytes("a"))).isEqualTo(repeatedBytes(40, 1));
      assertThat(store.get(bytes("b"))).isEqualTo(repeatedBytes(40, 2));
      assertThat(store.get(bytes("c"))).isEqualTo(repeatedBytes(40, 3));
      assertThat(store.get(bytes("d"))).isNull();
    }
  }

  @Test
  void splitLeavesAndNewRootFitConfiguredPageSize() {
    try (InMemoryPageStore pageStore = new InMemoryPageStore(options);
        BTreeStore store = new BTreeStore(pageStore, options)) {
      store.put(bytes("a"), repeatedBytes(40, 1));
      store.put(bytes("b"), repeatedBytes(40, 2));
      store.put(bytes("c"), repeatedBytes(40, 3));

      Header header = pageStore.readHeader();
      InternalNode root =
          assertInstanceOf(
              InternalNode.class,
              nodeCodec.decode(pageStore.readPage(header.rootPageId()), options, header.rootPageId()));
      LeafNode left =
          assertInstanceOf(
              LeafNode.class,
              nodeCodec.decode(pageStore.readPage(root.childPageIds().get(0)), options));
      LeafNode right =
          assertInstanceOf(
              LeafNode.class,
              nodeCodec.decode(pageStore.readPage(root.childPageIds().get(1)), options));

      assertThat(sizeEstimator.fits(root, options.pageSize())).isTrue();
      assertThat(sizeEstimator.fits(left, options.pageSize())).isTrue();
      assertThat(sizeEstimator.fits(right, options.pageSize())).isTrue();
    }
  }

  @Test
  void promotedSeparatorRoutesBoundaryKeyToRightLeaf() {
    try (InMemoryPageStore pageStore = new InMemoryPageStore(options);
        BTreeStore store = new BTreeStore(pageStore, options)) {
      store.put(bytes("a"), repeatedBytes(40, 1));
      store.put(bytes("b"), repeatedBytes(40, 2));
      store.put(bytes("c"), repeatedBytes(40, 3));

      assertThat(store.get(bytes("b"))).isEqualTo(repeatedBytes(40, 2));
    }
  }

  @Test
  void leafSplitChoosesMostBalancedSerializedSize() {
    BTreeOptions splitOptions = new BTreeOptions(160, ByteOrder.BIG_ENDIAN, 0);
    try (InMemoryPageStore pageStore = new InMemoryPageStore(splitOptions)) {
      PageAllocator pageAllocator = new PageAllocator(pageStore, splitOptions);
      LeafNodeSplitter splitter =
          new LeafNodeSplitter(
              splitOptions,
              pageAllocator,
              new NodePageRepository(pageStore, splitOptions, nodeCodec),
              sizeEstimator);
      List<byte[]> keys = new ArrayList<>();
      List<byte[]> values = new ArrayList<>();
      for (int i = 0; i < 6; i++) {
        keys.add(bytes("k%d".formatted(i)));
        values.add(repeatedBytes(20, i));
      }

      var split = splitter.split(keys, values);
      LeafNode left =
          assertInstanceOf(
              LeafNode.class,
              nodeCodec.decode(pageStore.readPage(split.leftPageId()), splitOptions, split.leftPageId()));
      LeafNode right =
          assertInstanceOf(
              LeafNode.class,
              nodeCodec.decode(pageStore.readPage(split.rightPageId()), splitOptions, split.rightPageId()));

      assertThat(left.keys()).containsExactly(bytes("k0"), bytes("k1"), bytes("k2"));
      assertThat(right.keys()).containsExactly(bytes("k3"), bytes("k4"), bytes("k5"));
      assertThat(split.separatorKey()).isEqualTo(bytes("k3"));
      assertThat(Math.abs(sizeEstimator.leafSize(left) - sizeEstimator.leafSize(right))).isZero();
    }
  }

  @Test
  void ascendingInsertsDoNotPeelOffSingleEntryLeavesWhenPagesHaveRoom() {
    BTreeOptions splitOptions = new BTreeOptions(512, ByteOrder.BIG_ENDIAN, 0);
    try (InMemoryPageStore pageStore = new InMemoryPageStore(splitOptions);
        BTreeStore store = new BTreeStore(pageStore, splitOptions)) {
      for (int i = 0; i < 36; i++) {
        store.put(bytes("demo:%02d".formatted(i)), bytes("human friendly value number %02d".formatted(i)));
      }

      Header header = pageStore.readHeader();
      List<Integer> leafKeyCounts = new ArrayList<>();
      collectLeafKeyCounts(pageStore, splitOptions, header.rootPageId(), leafKeyCounts);

      assertThat(leafKeyCounts).hasSizeGreaterThan(1);
      assertThat(leafKeyCounts).allMatch(count -> count >= 3);
    }
  }

  private void collectLeafKeyCounts(
      InMemoryPageStore pageStore, BTreeOptions options, long pageId, List<Integer> leafKeyCounts) {
    Node node = nodeCodec.decode(pageStore.readPage(pageId), options, pageId);
    switch (node) {
      case LeafNode leafNode -> leafKeyCounts.add(leafNode.keyCount());
      case InternalNode internalNode -> {
        for (long childPageId : internalNode.childPageIds()) {
          collectLeafKeyCounts(pageStore, options, childPageId, leafKeyCounts);
        }
      }
    }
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
