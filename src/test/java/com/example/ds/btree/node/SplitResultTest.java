package com.example.ds.btree.node;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

class SplitResultTest {
  @Test
  void defensivelyCopiesSeparatorKey() {
    byte[] separator = new byte[] {1};
    SplitResult result = new SplitResult(separator, 2, 3);

    separator[0] = 9;
    byte[] returned = result.separatorKey();
    returned[0] = 8;

    assertThat(result.separatorKey()).containsExactly((byte) 1);
  }

  @Test
  void validatesPageIds() {
    assertThrows(IllegalArgumentException.class, () -> new SplitResult(new byte[] {1}, 0, 3));
    assertThrows(IllegalArgumentException.class, () -> new SplitResult(new byte[] {1}, 2, 0));
  }
}
