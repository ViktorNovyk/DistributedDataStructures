package com.example.ds.btree;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

import com.example.ds.btree.node.InternalNode;
import com.example.ds.btree.node.LeafNode;
import com.example.ds.btree.page.Header;
import com.example.ds.btree.page.InMemoryPageStore;
import com.example.ds.btree.page.PageAllocator;
import com.example.ds.btree.serde.NodeCodec;
import com.example.ds.btree.serde.SizeEstimator;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

class CopyOnWriteInserterTest {
  private final BTreeOptions options = new BTreeOptions(128, ByteOrder.BIG_ENDIAN, 0);
  private final NodeCodec nodeCodec = new NodeCodec();
  private final SizeEstimator sizeEstimator = new SizeEstimator();

  @Test
  void leafInsertThatFitsWritesReplacementPageAndRetiresOldLeaf() {
    try (InMemoryPageStore pageStore = new InMemoryPageStore(options)) {
      TestContext context = context(pageStore);
      LeafNode leaf = new LeafNode(1, List.of(bytes("b")), List.of(repeatedBytes(20, 2)));
      context.nodePages.write(1, leaf);

      CopyOnWriteInserter.Replaced result =
          assertInstanceOf(
              CopyOnWriteInserter.Replaced.class,
              context.inserter.insert(leaf, bytes("a"), repeatedBytes(20, 1)));

      assertThat(result.pageId()).isEqualTo(2L);
      assertThat(result.retiredPageIds()).containsExactly(1L);

      LeafNode replacement =
          assertInstanceOf(LeafNode.class, context.nodePages.read(result.pageId()));
      assertThat(replacement.keys()).containsExactly(bytes("a"), bytes("b"));
      assertThat(replacement.values()).containsExactly(repeatedBytes(20, 1), repeatedBytes(20, 2));
    }
  }

  @Test
  void leafOverwriteThatFitsKeepsKeyOrderAndRetiresOldLeaf() {
    try (InMemoryPageStore pageStore = new InMemoryPageStore(options)) {
      TestContext context = context(pageStore);
      LeafNode leaf =
          new LeafNode(
              1,
              List.of(bytes("a"), bytes("b")),
              List.of(repeatedBytes(20, 1), repeatedBytes(20, 2)));
      context.nodePages.write(1, leaf);

      CopyOnWriteInserter.Replaced result =
          assertInstanceOf(
              CopyOnWriteInserter.Replaced.class,
              context.inserter.insert(leaf, bytes("a"), repeatedBytes(20, 7)));

      assertThat(result.pageId()).isEqualTo(2L);
      assertThat(result.retiredPageIds()).containsExactly(1L);

      LeafNode replacement =
          assertInstanceOf(LeafNode.class, context.nodePages.read(result.pageId()));
      assertThat(replacement.keys()).containsExactly(bytes("a"), bytes("b"));
      assertThat(replacement.values()).containsExactly(repeatedBytes(20, 7), repeatedBytes(20, 2));
    }
  }

  @Test
  void leafInsertThatDoesNotFitReturnsSplitAndRetiresOldLeaf() {
    try (InMemoryPageStore pageStore = new InMemoryPageStore(options)) {
      TestContext context = context(pageStore);
      LeafNode leaf =
          new LeafNode(
              1,
              List.of(bytes("a"), bytes("b")),
              List.of(repeatedBytes(40, 1), repeatedBytes(40, 2)));
      context.nodePages.write(1, leaf);

      CopyOnWriteInserter.Split result =
          assertInstanceOf(
              CopyOnWriteInserter.Split.class,
              context.inserter.insert(leaf, bytes("c"), repeatedBytes(40, 3)));

      assertThat(result.retiredPageIds()).containsExactly(1L);
      assertThat(result.result().separatorKey()).isEqualTo(bytes("b"));
      assertThat(result.result().leftPageId()).isEqualTo(2L);
      assertThat(result.result().rightPageId()).isEqualTo(3L);

      LeafNode left =
          assertInstanceOf(LeafNode.class, context.nodePages.read(result.result().leftPageId()));
      LeafNode right =
          assertInstanceOf(LeafNode.class, context.nodePages.read(result.result().rightPageId()));
      assertThat(left.keys()).containsExactly(bytes("a"));
      assertThat(right.keys()).containsExactly(bytes("b"), bytes("c"));
    }
  }

  @Test
  void internalChildReplaceCopiesInternalAndRetiresChildThenInternal() {
    try (InMemoryPageStore pageStore = new InMemoryPageStore(options)) {
      TestContext context = context(pageStore);
      seedPageCount(pageStore, 5);
      LeafNode left = new LeafNode(2, List.of(bytes("a")), List.of(repeatedBytes(20, 1)));
      LeafNode right = new LeafNode(3, List.of(bytes("c")), List.of(repeatedBytes(20, 3)));
      InternalNode internal = new InternalNode(4, List.of(bytes("b")), List.of(2L, 3L));
      context.nodePages.write(2, left);
      context.nodePages.write(3, right);
      context.nodePages.write(4, internal);

      CopyOnWriteInserter.Replaced result =
          assertInstanceOf(
              CopyOnWriteInserter.Replaced.class,
              context.inserter.insert(internal, bytes("a"), repeatedBytes(20, 7)));

      assertThat(result.pageId()).isEqualTo(6L);
      assertThat(result.retiredPageIds()).containsExactly(2L, 4L);

      InternalNode replacement =
          assertInstanceOf(InternalNode.class, context.nodePages.read(result.pageId()));
      assertThat(replacement.keys()).containsExactly(bytes("b"));
      assertThat(replacement.childPageIds()).containsExactly(5L, 3L);

      LeafNode copiedLeft =
          assertInstanceOf(
              LeafNode.class, context.nodePages.read(replacement.childPageIds().getFirst()));
      assertThat(copiedLeft.values()).containsExactly(repeatedBytes(20, 7));
    }
  }

  @Test
  void internalChildSplitInsertsSeparatorAndRetiresChildThenInternal() {
    try (InMemoryPageStore pageStore = new InMemoryPageStore(options)) {
      TestContext context = context(pageStore);
      seedPageCount(pageStore, 5);
      LeafNode left =
          new LeafNode(
              2,
              List.of(bytes("a"), bytes("b")),
              List.of(repeatedBytes(40, 1), repeatedBytes(40, 2)));
      LeafNode right = new LeafNode(3, List.of(bytes("d")), List.of(repeatedBytes(20, 4)));
      InternalNode internal = new InternalNode(4, List.of(bytes("d")), List.of(2L, 3L));
      context.nodePages.write(2, left);
      context.nodePages.write(3, right);
      context.nodePages.write(4, internal);

      CopyOnWriteInserter.Replaced result =
          assertInstanceOf(
              CopyOnWriteInserter.Replaced.class,
              context.inserter.insert(internal, bytes("c"), repeatedBytes(40, 3)));

      assertThat(result.pageId()).isEqualTo(7L);
      assertThat(result.retiredPageIds()).containsExactly(2L, 4L);

      InternalNode replacement =
          assertInstanceOf(InternalNode.class, context.nodePages.read(result.pageId()));
      assertThat(replacement.keys()).containsExactly(bytes("b"), bytes("d"));
      assertThat(replacement.childPageIds()).containsExactly(5L, 6L, 3L);
    }
  }

  private TestContext context(InMemoryPageStore pageStore) {
    PageAllocator pageAllocator = new PageAllocator(pageStore, options);
    NodePageRepository nodePages = new NodePageRepository(pageStore, options, nodeCodec);
    LeafNodeSplitter leafNodeSplitter =
        new LeafNodeSplitter(options, pageAllocator, nodePages, sizeEstimator);
    InternalNodeSplitter internalNodeSplitter =
        new InternalNodeSplitter(options, pageAllocator, nodePages, sizeEstimator);
    CopyOnWriteInserter inserter =
        new CopyOnWriteInserter(
            options, sizeEstimator, pageAllocator, leafNodeSplitter, internalNodeSplitter, nodePages);
    return new TestContext(nodePages, inserter);
  }

  private static byte[] bytes(String value) {
    return value.getBytes(StandardCharsets.UTF_8);
  }

  private void seedPageCount(InMemoryPageStore pageStore, long pageCount) {
    pageStore.ensurePageCount(pageCount);
    Header header = pageStore.readHeader();
    pageStore.writeHeader(
        new Header(header.rootPageId(), header.freeListHead(), pageCount, header.pageSize()));
  }

  private static byte[] repeatedBytes(int count, int value) {
    byte[] bytes = new byte[count];
    Arrays.fill(bytes, (byte) value);
    return bytes;
  }

  private record TestContext(NodePageRepository nodePages, CopyOnWriteInserter inserter) {}
}
