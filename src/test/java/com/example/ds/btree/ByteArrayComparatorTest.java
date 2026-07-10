package com.example.ds.btree;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

class ByteArrayComparatorTest {
  private final ByteArrayComparator comparator = ByteArrayComparator.INSTANCE;

  @Test
  void comparesEmptyArraysAsEqual() {
    assertThat(comparator.compare(new byte[0], new byte[0])).isZero();
  }

  @Test
  void comparesEqualArraysAsEqual() {
    assertThat(comparator.compare(bytes(1, 2, 3), bytes(1, 2, 3))).isZero();
  }

  @Test
  void ordersPrefixBeforeLongerArray() {
    assertThat(comparator.compare(bytes(1, 2), bytes(1, 2, 0))).isNegative();
    assertThat(comparator.compare(bytes(1, 2, 0), bytes(1, 2))).isPositive();
  }

  @Test
  void comparesBytesAsUnsignedValues() {
    assertThat(comparator.compare(bytes(0xFF), bytes(0x01))).isPositive();
    assertThat(comparator.compare(bytes(0x01), bytes(0xFF))).isNegative();
  }

  @Test
  void rejectsNullArrays() {
    assertThrows(NullPointerException.class, () -> comparator.compare(null, new byte[0]));
    assertThrows(NullPointerException.class, () -> comparator.compare(new byte[0], null));
  }

  private static byte[] bytes(int... values) {
    byte[] bytes = new byte[values.length];
    for (int i = 0; i < values.length; i++) {
      bytes[i] = (byte) values[i];
    }
    return bytes;
  }
}
