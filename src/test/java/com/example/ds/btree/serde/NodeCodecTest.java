package com.example.ds.btree.serde;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.example.ds.btree.BTreeException;
import com.example.ds.btree.BTreeOptions;
import com.example.ds.btree.node.InternalNode;
import com.example.ds.btree.node.LeafNode;
import com.example.ds.btree.node.Node;
import com.example.ds.btree.page.PageType;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.List;
import org.junit.jupiter.api.Test;

class NodeCodecTest {
  private final NodeCodec codec = new NodeCodec();
  private final SizeEstimator sizeEstimator = new SizeEstimator();
  private final BTreeOptions options = new BTreeOptions(256, ByteOrder.BIG_ENDIAN, 0);

  @Test
  void roundTripsEmptyLeaf() {
    LeafNode leaf = new LeafNode(1, List.of(), List.of());

    Node decoded = codec.decode(codec.encode(leaf, options), options, 1);

    LeafNode decodedLeaf = assertInstanceOf(LeafNode.class, decoded);
    assertThat(decodedLeaf.pageId()).isEqualTo(1);
    assertThat(decodedLeaf.keys()).isEmpty();
    assertThat(decodedLeaf.values()).isEmpty();
  }

  @Test
  void roundTripsLeafWithVariableLengthEntries() {
    LeafNode leaf =
        new LeafNode(
            2,
            List.of(bytes(1), bytes(2, 3), bytes(4, 5, 6)),
            List.of(bytes(10, 11), bytes(20), bytes(30, 31, 32)));

    Node decoded = codec.decode(codec.encode(leaf, options), options, 2);

    LeafNode decodedLeaf = assertInstanceOf(LeafNode.class, decoded);
    assertThat(decodedLeaf.pageId()).isEqualTo(2);
    assertThat(decodedLeaf.keys()).containsExactly(bytes(1), bytes(2, 3), bytes(4, 5, 6));
    assertThat(decodedLeaf.values()).containsExactly(bytes(10, 11), bytes(20), bytes(30, 31, 32));
  }

  @Test
  void roundTripsInternalNode() {
    InternalNode internal =
        new InternalNode(
            7,
            List.of(bytes(3), bytes(9, 10)),
            List.of(1L, 4L, 8L));

    Node decoded = codec.decode(codec.encode(internal, options), options, 7);

    InternalNode decodedInternal = assertInstanceOf(InternalNode.class, decoded);
    assertThat(decodedInternal.pageId()).isEqualTo(7);
    assertThat(decodedInternal.keys()).containsExactly(bytes(3), bytes(9, 10));
    assertThat(decodedInternal.childPageIds()).containsExactly(1L, 4L, 8L);
  }

  @Test
  void encodedPageIsExactlyOnePageAndPositionedAtStart() {
    LeafNode leaf = new LeafNode(1, List.of(bytes(1)), List.of(bytes(2)));

    ByteBuffer encoded = codec.encode(leaf, options);

    assertThat(encoded.capacity()).isEqualTo(options.pageSize());
    assertThat(encoded.limit()).isEqualTo(options.pageSize());
    assertThat(encoded.position()).isZero();
  }

  @Test
  void estimatedSizeMatchesBytesWrittenBeforeZeroPadding() {
    LeafNode leaf = new LeafNode(1, List.of(bytes(1), bytes(2, 3)), List.of(bytes(4), bytes(5, 6)));

    ByteBuffer encoded = codec.encode(leaf, options);
    int serializedSize = sizeEstimator.leafSize(leaf);

    for (int i = serializedSize; i < encoded.capacity(); i++) {
      assertThat(encoded.get(i)).isZero();
    }
  }

  @Test
  void rejectsOversizedNode() {
    BTreeOptions smallOptions = new BTreeOptions(128, ByteOrder.BIG_ENDIAN, 0);
    LeafNode leaf = new LeafNode(1, List.of(bytes(1)), List.of(repeatedBytes(120)));

    assertThrows(BTreeException.class, () -> codec.encode(leaf, smallOptions));
  }

  @Test
  void rejectsWrongMarker() {
    LeafNode leaf = new LeafNode(1, List.of(), List.of());
    ByteBuffer encoded = codec.encode(leaf, options);
    encoded.put(0, PageType.HEADER.marker());

    assertThrows(BTreeException.class, () -> codec.decode(encoded, options, 1));
  }

  @Test
  void rejectsPageIdMismatch() {
    LeafNode leaf = new LeafNode(1, List.of(), List.of());

    assertThrows(BTreeException.class, () -> codec.decode(codec.encode(leaf, options), options, 2));
  }

  @Test
  void rejectsNegativeKeyCount() {
    LeafNode leaf = new LeafNode(1, List.of(), List.of());
    ByteBuffer encoded = codec.encode(leaf, options);
    encoded.putInt(9, -1);

    assertThrows(BTreeException.class, () -> codec.decode(encoded, options, 1));
  }

  @Test
  void rejectsMalformedInternalChildPageId() {
    InternalNode internal = new InternalNode(3, List.of(bytes(5)), List.of(1L, 2L));
    ByteBuffer encoded = codec.encode(internal, options);
    int firstChildOffset = 1 + 8 + 4 + 4 + 1;
    encoded.putLong(firstChildOffset, 0L);

    assertThrows(BTreeException.class, () -> codec.decode(encoded, options, 3));
  }

  @Test
  void rejectsLengthThatExceedsRemainingPageBytes() {
    LeafNode leaf = new LeafNode(1, List.of(bytes(1)), List.of(bytes(2)));
    ByteBuffer encoded = codec.encode(leaf, options);
    encoded.putInt(13, options.pageSize());

    assertThrows(BTreeException.class, () -> codec.decode(encoded, options, 1));
  }

  @Test
  void rejectsWrongBufferSize() {
    ByteBuffer wrongSize = ByteBuffer.allocate(128).order(ByteOrder.BIG_ENDIAN);

    assertThrows(BTreeException.class, () -> codec.decode(wrongSize, options));
  }

  private static byte[] bytes(int... values) {
    byte[] bytes = new byte[values.length];
    for (int i = 0; i < values.length; i++) {
      bytes[i] = (byte) values[i];
    }
    return bytes;
  }

  private static byte[] repeatedBytes(int count) {
    byte[] bytes = new byte[count];
    for (int i = 0; i < bytes.length; i++) {
      bytes[i] = (byte) i;
    }
    return bytes;
  }
}
