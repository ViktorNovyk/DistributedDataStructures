package com.example.ds.btree.reclaim;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

class RetiredPageTest {
  @Test
  void storesRetiredPageMetadata() {
    RetiredPage retiredPage = new RetiredPage(3, 7);

    assertThat(retiredPage.pageId()).isEqualTo(3);
    assertThat(retiredPage.retireEpoch()).isEqualTo(7);
  }

  @Test
  void validatesInputs() {
    assertThrows(IllegalArgumentException.class, () -> new RetiredPage(0, 1));
    assertThrows(IllegalArgumentException.class, () -> new RetiredPage(1, -1));
  }
}
