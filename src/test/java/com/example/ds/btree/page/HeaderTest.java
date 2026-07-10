package com.example.ds.btree.page;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

class HeaderTest {
  @Test
  void storesHeaderMetadata() {
    Header header = new Header(1, 0, 2, 4096);

    assertThat(header.rootPageId()).isEqualTo(1);
    assertThat(header.freeListHead()).isZero();
    assertThat(header.filePageCount()).isEqualTo(2);
    assertThat(header.pageSize()).isEqualTo(4096);
  }

  @Test
  void rejectsNegativePageIds() {
    assertThrows(IllegalArgumentException.class, () -> new Header(-1, 0, 2, 4096));
    assertThrows(IllegalArgumentException.class, () -> new Header(1, -1, 2, 4096));
  }

  @Test
  void rejectsInvalidPageSize() {
    assertThrows(IllegalArgumentException.class, () -> new Header(1, 0, 2, 0));
  }
}
