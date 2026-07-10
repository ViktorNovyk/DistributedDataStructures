package com.example.ds.btree.node;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.example.ds.btree.page.PageType;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class LeafNodeTest {
  @Test
  void storesLeafMetadata() {
    LeafNode node =
        new LeafNode(
            7,
            List.of(bytes(1), bytes(2)),
            List.of(bytes(10), bytes(20)));

    assertThat(node.pageId()).isEqualTo(7);
    assertThat(node.type()).isEqualTo(PageType.LEAF);
    assertThat(node.keyCount()).isEqualTo(2);
    assertThat(node.keys()).containsExactly(bytes(1), bytes(2));
    assertThat(node.values()).containsExactly(bytes(10), bytes(20));
  }

  @Test
  void rejectsMismatchedKeyAndValueCounts() {
    assertThrows(
        IllegalArgumentException.class,
        () -> new LeafNode(1, List.of(bytes(1)), List.of(bytes(10), bytes(20))));
  }

  @Test
  void rejectsReservedOrNegativePageId() {
    assertThrows(IllegalArgumentException.class, () -> new LeafNode(0, List.of(), List.of()));
    assertThrows(IllegalArgumentException.class, () -> new LeafNode(-1, List.of(), List.of()));
  }

  @Test
  void rejectsNullKeyOrValueArrays() {
    List<byte[]> keys = new ArrayList<>();
    keys.add(null);

    List<byte[]> values = new ArrayList<>();
    values.add(bytes(1));

    assertThrows(NullPointerException.class, () -> new LeafNode(1, keys, values));

    keys.set(0, bytes(1));
    values.set(0, null);

    assertThrows(NullPointerException.class, () -> new LeafNode(1, keys, values));
  }

  @Test
  void defensivelyCopiesConstructorArrays() {
    byte[] key = bytes(1);
    byte[] value = bytes(10);
    LeafNode node = new LeafNode(1, List.of(key), List.of(value));

    key[0] = 99;
    value[0] = 100;

    assertThat(node.keys()).containsExactly(bytes(1));
    assertThat(node.values()).containsExactly(bytes(10));
  }

  @Test
  void defensivelyCopiesReturnedArrays() {
    LeafNode node = new LeafNode(1, List.of(bytes(1)), List.of(bytes(10)));

    List<byte[]> keys = node.keys();
    List<byte[]> values = node.values();
    keys.getFirst()[0] = 99;
    values.getFirst()[0] = 100;

    assertThat(node.keys()).containsExactly(bytes(1));
    assertThat(node.values()).containsExactly(bytes(10));
  }

  private static byte[] bytes(int... values) {
    byte[] bytes = new byte[values.length];
    for (int i = 0; i < values.length; i++) {
      bytes[i] = (byte) values[i];
    }
    return bytes;
  }
}
