package com.example.ds.btree.page;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.example.ds.btree.BTreeException;
import com.example.ds.btree.BTreeOptions;
import com.example.ds.btree.serde.FreeListCodec;
import java.nio.ByteOrder;
import org.junit.jupiter.api.Test;

class PageAllocatorTest {
  private final BTreeOptions options = new BTreeOptions(256, ByteOrder.BIG_ENDIAN, 0);

  @Test
  void allocatesIncreasingPageIds() {
    try (InMemoryPageStore pageStore = new InMemoryPageStore(options)) {
      PageAllocator allocator = new PageAllocator(pageStore, options);

      assertThat(allocator.allocatePage()).isEqualTo(2);
      assertThat(allocator.allocatePage()).isEqualTo(3);
      assertThat(allocator.allocatePage()).isEqualTo(4);
    }
  }

  @Test
  void updatesFilePageCount() {
    try (InMemoryPageStore pageStore = new InMemoryPageStore(options)) {
      PageAllocator allocator = new PageAllocator(pageStore, options);

      long pageId = allocator.allocatePage();

      Header header = pageStore.readHeader();
      assertThat(pageId).isEqualTo(2);
      assertThat(header.filePageCount()).isEqualTo(3);
      assertThat(pageStore.pageCount()).isEqualTo(3);
    }
  }

  @Test
  void preservesRootAndFreeListMetadataWhenExtendingFile() {
    try (InMemoryPageStore pageStore = new InMemoryPageStore(options)) {
      pageStore.writeHeader(new Header(1, 0, 2, options.pageSize()));
      PageAllocator allocator = new PageAllocator(pageStore, options);

      assertThat(allocator.allocatePage()).isEqualTo(2);

      Header header = pageStore.readHeader();
      assertThat(header.rootPageId()).isEqualTo(1);
      assertThat(header.freeListHead()).isZero();
      assertThat(header.filePageCount()).isEqualTo(3);
    }
  }

  @Test
  void doesNotAllocateHeaderPage() {
    try (InMemoryPageStore pageStore = new InMemoryPageStore(options)) {
      PageAllocator allocator = new PageAllocator(pageStore, options);

      long pageId = allocator.allocatePage();

      assertThat(pageId).isPositive();
      assertThat(pageId).isNotZero();
    }
  }

  @Test
  void releasedPageIsAllocatedAgainBeforeExtendingFile() {
    try (InMemoryPageStore pageStore = new InMemoryPageStore(options)) {
      PageAllocator allocator = new PageAllocator(pageStore, options);
      long firstAllocated = allocator.allocatePage();
      long filePageCount = pageStore.readHeader().filePageCount();

      allocator.releasePage(firstAllocated);

      assertThat(allocator.allocatePage()).isEqualTo(firstAllocated);
      assertThat(pageStore.readHeader().filePageCount()).isEqualTo(filePageCount + 1);
    }
  }

  @Test
  void multipleReleasedPagesAreReusedFromFreeListHead() {
    try (InMemoryPageStore pageStore = new InMemoryPageStore(options)) {
      PageAllocator allocator = new PageAllocator(pageStore, options);
      long first = allocator.allocatePage();
      long second = allocator.allocatePage();

      allocator.releasePage(first);
      allocator.releasePage(second);

      assertThat(allocator.allocatePage()).isEqualTo(second);
      assertThat(allocator.allocatePage()).isEqualTo(first);
    }
  }

  @Test
  void freeListHeadPersistsInHeader() {
    try (InMemoryPageStore pageStore = new InMemoryPageStore(options)) {
      PageAllocator allocator = new PageAllocator(pageStore, options);
      long released = allocator.allocatePage();

      allocator.releasePage(released);

      Header header = pageStore.readHeader();
      assertThat(header.freeListHead()).isPositive();
      FreeListPage freeListPage =
          new FreeListCodec().decode(pageStore.readPage(header.freeListHead()), options, header.freeListHead());
      assertThat(freeListPage.freePageIds()).containsExactly(released);
    }
  }

  @Test
  void allocationExtendsFileOnlyWhenFreeListIsEmpty() {
    try (InMemoryPageStore pageStore = new InMemoryPageStore(options)) {
      PageAllocator allocator = new PageAllocator(pageStore, options);
      long released = allocator.allocatePage();
      allocator.releasePage(released);

      long pageCountAfterRelease = pageStore.readHeader().filePageCount();
      long freeListHead = pageStore.readHeader().freeListHead();
      assertThat(allocator.allocatePage()).isEqualTo(released);
      assertThat(pageStore.readHeader().filePageCount()).isEqualTo(pageCountAfterRelease);
      assertThat(pageStore.readHeader().freeListHead()).isEqualTo(freeListHead);

      long extended = allocator.allocatePage();
      assertThat(extended).isEqualTo(pageCountAfterRelease);
      assertThat(pageStore.readHeader().filePageCount()).isEqualTo(pageCountAfterRelease + 1);
    }
  }

  @Test
  void emptyFreeListHeadRemainsActiveMetadataPage() {
    try (InMemoryPageStore pageStore = new InMemoryPageStore(options)) {
      PageAllocator allocator = new PageAllocator(pageStore, options);
      long released = allocator.allocatePage();
      allocator.releasePage(released);
      long freeListHead = pageStore.readHeader().freeListHead();

      assertThat(allocator.allocatePage()).isEqualTo(released);

      Header header = pageStore.readHeader();
      assertThat(header.freeListHead()).isEqualTo(freeListHead);
      FreeListPage freeListPage =
          new FreeListCodec().decode(pageStore.readPage(freeListHead), options, freeListHead);
      assertThat(freeListPage.freePageIds()).isEmpty();
    }
  }

  @Test
  void releaseAfterEmptyingFreeListReusesSameMetadataHead() {
    try (InMemoryPageStore pageStore = new InMemoryPageStore(options)) {
      PageAllocator allocator = new PageAllocator(pageStore, options);
      long first = allocator.allocatePage();
      long second = allocator.allocatePage();
      allocator.releasePage(first);
      long freeListHead = pageStore.readHeader().freeListHead();
      assertThat(allocator.allocatePage()).isEqualTo(first);

      allocator.releasePage(second);

      Header header = pageStore.readHeader();
      assertThat(header.freeListHead()).isEqualTo(freeListHead);
      FreeListPage freeListPage =
          new FreeListCodec().decode(pageStore.readPage(freeListHead), options, freeListHead);
      assertThat(freeListPage.freePageIds()).containsExactly(second);
    }
  }

  @Test
  void allocationSkipsEmptyFreeListHeadAndReusesChainedPagesBeforeExtending() {
    BTreeOptions smallOptions = new BTreeOptions(128, ByteOrder.BIG_ENDIAN, 0);
    FreeListCodec freeListCodec = new FreeListCodec();
    try (InMemoryPageStore pageStore = new InMemoryPageStore(smallOptions)) {
      PageAllocator allocator = new PageAllocator(pageStore, smallOptions);
      int maxFreePageIds = freeListCodec.maxFreePageIds(smallOptions.pageSize());
      long[] released = new long[maxFreePageIds + 1];
      for (int i = 0; i < released.length; i++) {
        released[i] = allocator.allocatePage();
      }
      long filePageCountBeforeReuse = pageStore.readHeader().filePageCount();

      for (long pageId : released) {
        allocator.releasePage(pageId);
      }
      long newestHead = pageStore.readHeader().freeListHead();

      assertThat(allocator.allocatePage()).isEqualTo(released[released.length - 1]);
      assertThat(pageStore.readHeader().freeListHead()).isEqualTo(newestHead);

      long reusedFromChainedPage = allocator.allocatePage();

      assertThat(java.util.Arrays.stream(java.util.Arrays.copyOf(released, maxFreePageIds)).boxed())
          .contains(reusedFromChainedPage);
      assertThat(pageStore.readHeader().filePageCount()).isEqualTo(filePageCountBeforeReuse + 2);
      assertThat(pageStore.readHeader().freeListHead()).isNotEqualTo(newestHead);
    }
  }

  @Test
  void rejectsInvalidReleasePageIds() {
    try (InMemoryPageStore pageStore = new InMemoryPageStore(options)) {
      PageAllocator allocator = new PageAllocator(pageStore, options);

      assertThrows(IllegalArgumentException.class, () -> allocator.releasePage(0));
      assertThrows(BTreeException.class, () -> allocator.releasePage(pageStore.pageCount()));
    }
  }
}
