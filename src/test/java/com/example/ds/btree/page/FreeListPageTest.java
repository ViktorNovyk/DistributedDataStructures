package com.example.ds.btree.page;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class FreeListPageTest {
  @Test
  void storesFreeListMetadata() {
    FreeListPage page = new FreeListPage(5, 7, List.of(2L, 3L));

    assertThat(page.pageId()).isEqualTo(5);
    assertThat(page.nextPageId()).isEqualTo(7);
    assertThat(page.freePageIds()).containsExactly(2L, 3L);
  }

  @Test
  void defensivelyCopiesAndExposesImmutableFreePageIds() {
    List<Long> ids = new ArrayList<>();
    ids.add(2L);
    FreeListPage page = new FreeListPage(5, 0, ids);

    ids.set(0, 3L);

    assertThat(page.freePageIds()).containsExactly(2L);
    assertThrows(UnsupportedOperationException.class, () -> page.freePageIds().add(4L));
  }

  @Test
  void rejectsInvalidPageIds() {
    assertThrows(IllegalArgumentException.class, () -> new FreeListPage(0, 0, List.of()));
    assertThrows(IllegalArgumentException.class, () -> new FreeListPage(1, -1, List.of()));
    assertThrows(IllegalArgumentException.class, () -> new FreeListPage(1, 0, List.of(0L)));
    assertThrows(IllegalArgumentException.class, () -> new FreeListPage(1, 0, List.of(1L)));
  }

  @Test
  void rejectsNullFreePageIds() {
    List<Long> ids = new ArrayList<>();
    ids.add(null);

    assertThrows(NullPointerException.class, () -> new FreeListPage(1, 0, ids));
  }
}
