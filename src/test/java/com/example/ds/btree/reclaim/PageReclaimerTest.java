package com.example.ds.btree.reclaim;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.ds.btree.BTreeOptions;
import com.example.ds.btree.page.InMemoryPageStore;
import com.example.ds.btree.page.PageAllocator;
import java.nio.ByteOrder;
import java.util.List;
import org.junit.jupiter.api.Test;

class PageReclaimerTest {
  private final BTreeOptions options = new BTreeOptions(256, ByteOrder.BIG_ENDIAN, 0);

  @Test
  void retiringPagesDoesNotImmediatelyReleaseThem() {
    try (InMemoryPageStore pageStore = new InMemoryPageStore(options)) {
      PageAllocator allocator = new PageAllocator(pageStore, options);
      PageReclaimer reclaimer = new PageReclaimer(allocator);
      long pageId = allocator.allocatePage();
      long pageCount = pageStore.readHeader().filePageCount();

      reclaimer.retirePages(List.of(pageId), 1);

      assertThat(reclaimer.pendingRetiredPages()).containsExactly(new RetiredPage(pageId, 1));
      assertThat(allocator.allocatePage()).isEqualTo(pageCount);
    }
  }

  @Test
  void safeRetiredPagesMoveToFreeList() {
    try (InMemoryPageStore pageStore = new InMemoryPageStore(options)) {
      PageAllocator allocator = new PageAllocator(pageStore, options);
      PageReclaimer reclaimer = new PageReclaimer(allocator);
      long pageId = allocator.allocatePage();

      reclaimer.retirePages(List.of(pageId), 1);
      assertThat(reclaimer.reclaimSafePages(2)).isEqualTo(1);

      assertThat(allocator.allocatePage()).isEqualTo(pageId);
      assertThat(reclaimer.pendingRetiredPages()).isEmpty();
    }
  }

  @Test
  void pagesAtCurrentMinimumReaderEpochAreNotSafeYet() {
    try (InMemoryPageStore pageStore = new InMemoryPageStore(options)) {
      PageAllocator allocator = new PageAllocator(pageStore, options);
      PageReclaimer reclaimer = new PageReclaimer(allocator);
      long pageId = allocator.allocatePage();

      reclaimer.retirePages(List.of(pageId), 2);

      assertThat(reclaimer.reclaimSafePages(2)).isZero();
      assertThat(reclaimer.pendingRetiredPages()).containsExactly(new RetiredPage(pageId, 2));
    }
  }

  @Test
  void reclaimAllReleasesEveryPendingPage() {
    try (InMemoryPageStore pageStore = new InMemoryPageStore(options)) {
      PageAllocator allocator = new PageAllocator(pageStore, options);
      PageReclaimer reclaimer = new PageReclaimer(allocator);
      long first = allocator.allocatePage();
      long second = allocator.allocatePage();

      reclaimer.retirePages(List.of(first, second), 1);

      assertThat(reclaimer.reclaimAll()).isEqualTo(2);
      assertThat(allocator.allocatePage()).isEqualTo(second);
      assertThat(allocator.allocatePage()).isEqualTo(first);
    }
  }
}
