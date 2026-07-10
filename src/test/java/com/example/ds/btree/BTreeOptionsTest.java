package com.example.ds.btree;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.nio.ByteOrder;
import org.junit.jupiter.api.Test;

class BTreeOptionsTest {
  @Test
  void defaultsUseExpectedValues() {
    BTreeOptions options = BTreeOptions.defaults();

    assertThat(options.pageSize()).isEqualTo(4096);
    assertThat(options.byteOrder()).isEqualTo(ByteOrder.BIG_ENDIAN);
    assertThat(options.nullPageId()).isZero();
  }

  @Test
  void rejectsTooSmallPageSize() {
    assertThrows(
        IllegalArgumentException.class,
        () -> new BTreeOptions(127, ByteOrder.BIG_ENDIAN, 0));
  }

  @Test
  void rejectsMissingByteOrder() {
    assertThrows(NullPointerException.class, () -> new BTreeOptions(4096, null, 0));
  }

  @Test
  void rejectsNegativeNullPageId() {
    assertThrows(
        IllegalArgumentException.class,
        () -> new BTreeOptions(4096, ByteOrder.BIG_ENDIAN, -1));
  }
}
