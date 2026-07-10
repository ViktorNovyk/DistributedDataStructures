package com.example.ds.btree;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

import com.example.ds.btree.node.InternalNode;
import com.example.ds.btree.node.SplitResult;
import com.example.ds.btree.page.InMemoryPageStore;
import com.example.ds.btree.page.PageAllocator;
import com.example.ds.btree.serde.NodeCodec;
import com.example.ds.btree.serde.SizeEstimator;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

class InternalNodeSplitterTest {
  private final BTreeOptions options = new BTreeOptions(128, ByteOrder.BIG_ENDIAN, 0);
  private final NodeCodec nodeCodec = new NodeCodec();
  private final SizeEstimator sizeEstimator = new SizeEstimator();

  @Test
  void splitsInternalNodeAroundBestSeparatorAndWritesChildrenInAllocationOrder() {
    try (InMemoryPageStore pageStore = new InMemoryPageStore(options)) {
      InternalNodeSplitter splitter =
          new InternalNodeSplitter(
              options,
              new PageAllocator(pageStore, options),
              new NodePageRepository(pageStore, options, nodeCodec),
              sizeEstimator);

      SplitResult result =
          splitter.split(
              List.of(bytes("b"), bytes("d"), bytes("f")),
              List.of(10L, 11L, 12L, 13L));

      assertThat(result.separatorKey()).isEqualTo(bytes("d"));
      assertThat(result.leftPageId()).isEqualTo(2L);
      assertThat(result.rightPageId()).isEqualTo(3L);

      InternalNode left =
          assertInstanceOf(
              InternalNode.class,
              nodeCodec.decode(pageStore.readPage(result.leftPageId()), options, result.leftPageId()));
      InternalNode right =
          assertInstanceOf(
              InternalNode.class,
              nodeCodec.decode(pageStore.readPage(result.rightPageId()), options, result.rightPageId()));

      assertThat(left.keys()).containsExactly(bytes("b"));
      assertThat(left.childPageIds()).containsExactly(10L, 11L);
      assertThat(right.keys()).containsExactly(bytes("f"));
      assertThat(right.childPageIds()).containsExactly(12L, 13L);
    }
  }

  @Test
  void rejectsInternalNodeWithFewerThanThreeKeys() {
    try (InMemoryPageStore pageStore = new InMemoryPageStore(options)) {
      InternalNodeSplitter splitter =
          new InternalNodeSplitter(
              options,
              new PageAllocator(pageStore, options),
              new NodePageRepository(pageStore, options, nodeCodec),
              sizeEstimator);

      assertThatThrownBy(
              () -> splitter.split(List.of(bytes("b"), bytes("d")), List.of(10L, 11L, 12L)))
          .isInstanceOf(BTreeException.class)
          .hasMessage("Internal node cannot be split with fewer than three keys");
    }
  }

  @Test
  void rejectsInternalNodeThatCannotFitOnTwoPages() {
    try (InMemoryPageStore pageStore = new InMemoryPageStore(options)) {
      InternalNodeSplitter splitter =
          new InternalNodeSplitter(
              options,
              new PageAllocator(pageStore, options),
              new NodePageRepository(pageStore, options, nodeCodec),
              sizeEstimator);

      assertThatThrownBy(
              () ->
                  splitter.split(
                      List.of(repeatedBytes(120, 1), repeatedBytes(120, 2), repeatedBytes(120, 3)),
                      List.of(10L, 11L, 12L, 13L)))
          .isInstanceOf(BTreeException.class)
          .hasMessage("Updated internal node cannot be split into two pages");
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
