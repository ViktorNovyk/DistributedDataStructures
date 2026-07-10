package com.example.ds.btree.page;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.example.ds.btree.BTreeException;
import org.junit.jupiter.api.Test;

class PageTypeTest {
  @Test
  void exposesRequiredMarkers() {
    assertThat(PageType.HEADER.marker()).isEqualTo((byte) 0x2A);
    assertThat(PageType.LEAF.marker()).isEqualTo((byte) 0x01);
    assertThat(PageType.INTERNAL.marker()).isEqualTo((byte) 0x02);
    assertThat(PageType.FREE_LIST.marker()).isEqualTo((byte) 0x03);
  }

  @Test
  void resolvesPageTypeFromMarker() {
    assertThat(PageType.fromMarker((byte) 0x2A)).isEqualTo(PageType.HEADER);
    assertThat(PageType.fromMarker((byte) 0x01)).isEqualTo(PageType.LEAF);
    assertThat(PageType.fromMarker((byte) 0x02)).isEqualTo(PageType.INTERNAL);
    assertThat(PageType.fromMarker((byte) 0x03)).isEqualTo(PageType.FREE_LIST);
  }

  @Test
  void rejectsUnknownMarker() {
    assertThrows(BTreeException.class, () -> PageType.fromMarker((byte) 0x7F));
  }
}
