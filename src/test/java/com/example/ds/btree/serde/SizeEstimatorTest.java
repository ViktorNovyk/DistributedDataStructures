package com.example.ds.btree.serde;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.ds.btree.node.InternalNode;
import com.example.ds.btree.node.LeafNode;
import java.util.List;
import org.junit.jupiter.api.Test;

class SizeEstimatorTest {
  private final SizeEstimator estimator = new SizeEstimator();

  @Test
  void estimatesEmptyLeafSize() {
    LeafNode node = new LeafNode(1, List.of(), List.of());

    assertThat(estimator.leafSize(node)).isEqualTo(13);
  }

  @Test
  void estimatesLeafSizeWithVariableLengthEntries() {
    LeafNode node =
        new LeafNode(
            1,
            List.of(bytes(1), bytes(2, 3)),
            List.of(bytes(10, 11, 12), bytes(20)));

    assertThat(estimator.leafSize(node)).isEqualTo(13 + 4 + 1 + 4 + 3 + 4 + 2 + 4 + 1);
  }

  @Test
  void estimatesInternalSize() {
    InternalNode node = new InternalNode(2, List.of(bytes(1), bytes(2, 3)), List.of(1L, 3L, 4L));

    assertThat(estimator.internalSize(node)).isEqualTo(13 + 4 + 1 + 4 + 2 + 8 * 3);
  }

  @Test
  void checksWhetherNodeFitsPage() {
    LeafNode node = new LeafNode(1, List.of(bytes(1)), List.of(bytes(10, 11)));

    assertThat(estimator.fits(node, estimator.leafSize(node))).isTrue();
    assertThat(estimator.fits(node, estimator.leafSize(node) - 1)).isFalse();
  }

  private static byte[] bytes(int... values) {
    byte[] bytes = new byte[values.length];
    for (int i = 0; i < values.length; i++) {
      bytes[i] = (byte) values[i];
    }
    return bytes;
  }
}
