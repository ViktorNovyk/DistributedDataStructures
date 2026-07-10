package com.example.ds.btree.node;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.example.ds.btree.page.PageType;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class InternalNodeTest {
  @Test
  void storesInternalMetadata() {
    InternalNode node =
        new InternalNode(
            9,
            List.of(bytes(2), bytes(4)),
            List.of(1L, 3L, 5L));

    assertThat(node.pageId()).isEqualTo(9);
    assertThat(node.type()).isEqualTo(PageType.INTERNAL);
    assertThat(node.keyCount()).isEqualTo(2);
    assertThat(node.keys()).containsExactly(bytes(2), bytes(4));
    assertThat(node.childPageIds()).containsExactly(1L, 3L, 5L);
  }

  @Test
  void rejectsInvalidChildCount() {
    assertThrows(
        IllegalArgumentException.class,
        () -> new InternalNode(1, List.of(bytes(1)), List.of(2L)));
    assertThrows(
        IllegalArgumentException.class,
        () -> new InternalNode(1, List.of(bytes(1)), List.of(2L, 3L, 4L)));
  }

  @Test
  void rejectsReservedOrNegativePageIds() {
    assertThrows(
        IllegalArgumentException.class,
        () -> new InternalNode(0, List.of(bytes(1)), List.of(2L, 3L)));
    assertThrows(
        IllegalArgumentException.class,
        () -> new InternalNode(-1, List.of(bytes(1)), List.of(2L, 3L)));
    assertThrows(
        IllegalArgumentException.class,
        () -> new InternalNode(1, List.of(bytes(1)), List.of(0L, 3L)));
    assertThrows(
        IllegalArgumentException.class,
        () -> new InternalNode(1, List.of(bytes(1)), List.of(-2L, 3L)));
  }

  @Test
  void rejectsNullKeyOrChildPageId() {
    List<byte[]> keys = new ArrayList<>();
    keys.add(null);

    assertThrows(
        NullPointerException.class,
        () -> new InternalNode(1, keys, List.of(2L, 3L)));

    List<Long> childPageIds = new ArrayList<>();
    childPageIds.add(null);
    childPageIds.add(3L);

    assertThrows(
        NullPointerException.class,
        () -> new InternalNode(1, List.of(bytes(1)), childPageIds));
  }

  @Test
  void defensivelyCopiesConstructorArrays() {
    byte[] key = bytes(1);
    InternalNode node = new InternalNode(1, List.of(key), List.of(2L, 3L));

    key[0] = 99;

    assertThat(node.keys()).containsExactly(bytes(1));
  }

  @Test
  void defensivelyCopiesReturnedKeyArrays() {
    InternalNode node = new InternalNode(1, List.of(bytes(1)), List.of(2L, 3L));

    List<byte[]> keys = node.keys();
    keys.getFirst()[0] = 99;

    assertThat(node.keys()).containsExactly(bytes(1));
  }

  @Test
  void returnedChildPageIdsAreImmutable() {
    InternalNode node = new InternalNode(1, List.of(bytes(1)), List.of(2L, 3L));

    assertThrows(UnsupportedOperationException.class, () -> node.childPageIds().add(4L));
  }

  private static byte[] bytes(int... values) {
    byte[] bytes = new byte[values.length];
    for (int i = 0; i < values.length; i++) {
      bytes[i] = (byte) values[i];
    }
    return bytes;
  }
}
