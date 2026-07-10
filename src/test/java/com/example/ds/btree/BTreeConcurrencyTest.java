package com.example.ds.btree;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.ds.btree.page.Header;
import com.example.ds.btree.page.InMemoryPageStore;
import com.example.ds.btree.page.PageStore;
import java.nio.ByteOrder;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

class BTreeConcurrencyTest {
  @Test
  void readerDoesNotObserveNewRootBeforeRootHeaderUpdateCompletes() throws Exception {
    /*
     * Goal: verify copy-on-write publication ordering. A writer may have already written the new
     * root page, but readers must not observe that version until the persisted root id is updated.
     *
     * Flow: pause the writer inside writeRootPageId(), then read an existing key and the newly
     * inserted key while the writer is blocked at the publication point.
     *
     * Expected: the existing key is still readable from the old root, the new key is not visible
     * until writeRootPageId() completes, and then the new key becomes visible.
     */
    BTreeOptions options = new BTreeOptions(512, ByteOrder.BIG_ENDIAN, 0);
    try (BlockingRootHeaderPageStore pageStore =
            new BlockingRootHeaderPageStore(new InMemoryPageStore(options));
        BTreeStore store = new BTreeStore(pageStore, options)) {
      store.put(key(0), value(0));
      store.put(key(1), value(0));

      pageStore.blockNextRootHeaderWrite();
      ExecutorService executor = Executors.newFixedThreadPool(2);
      Future<?> writer = executor.submit(() -> store.put(key(2), value(2)));

      assertThat(pageStore.awaitBlockedRootHeaderWrite()).isTrue();

      Future<byte[]> existingReader = executor.submit(() -> store.get(key(0)));
      Future<byte[]> newKeyReader = executor.submit(() -> store.get(key(2)));
      assertThat(existingReader.get(1, TimeUnit.SECONDS)).isEqualTo(value(0));
      assertThat(newKeyReader.get(1, TimeUnit.SECONDS)).isNull();

      pageStore.releaseBlockedRootHeaderWrite();
      writer.get(1, TimeUnit.SECONDS);
      assertThat(store.get(key(2))).isEqualTo(value(2));

      executor.shutdown();
      assertThat(executor.awaitTermination(1, TimeUnit.SECONDS)).isTrue();
    }
  }

  @Test
  void readerCompletesWhileWriterIsPausedInsidePageWrite() throws Exception {
    /*
     * Goal: verify R5.2's non-blocking reader expectation for normal tree traversal.
     *
     * Flow: pause a writer while it holds the page-store monitor in writePage(), then start a
     * reader for a key that is reachable from the old published root.
     *
     * Expected: the reader completes before the writer is released, proving get() uses the
     * non-monitor readNodePage() path rather than waiting behind writer page writes.
     */
    BTreeOptions options = new BTreeOptions(512, ByteOrder.BIG_ENDIAN, 0);
    try (BlockingWritePageStore pageStore =
            new BlockingWritePageStore(new InMemoryPageStore(options));
        BTreeStore store = new BTreeStore(pageStore, options)) {
      store.put(key(0), value(0));
      store.put(key(1), value(0));

      pageStore.blockNextWrite();
      ExecutorService executor = Executors.newFixedThreadPool(2);
      Future<?> writer = executor.submit(() -> store.put(key(0), value(1)));

      assertThat(pageStore.awaitBlockedWrite()).isTrue();

      Future<byte[]> reader = executor.submit(() -> store.get(key(1)));
      assertThat(reader.get(1, TimeUnit.SECONDS)).isEqualTo(value(0));

      pageStore.releaseBlockedWrite();
      writer.get(1, TimeUnit.SECONDS);
      executor.shutdown();
      assertThat(executor.awaitTermination(1, TimeUnit.SECONDS)).isTrue();
    }
  }

  @Test
  void manyReadersObserveCompleteValuesDuringWrites() throws Exception {
    /*
     * Goal: stress the core no-torn-read property while one serialized writer repeatedly upserts
     * keys and many readers traverse the tree concurrently.
     *
     * Flow: preload fixed keys with fixed-width values, run several reader threads over those keys,
     * and let one writer repeatedly overwrite values with version-filled byte arrays.
     *
     * Expected: every read returns a complete value image: non-null, correct length, and all bytes
     * from one version. Readers must not observe malformed nodes, missing keys, or mixed bytes.
     */
    BTreeOptions options = new BTreeOptions(512, ByteOrder.BIG_ENDIAN, 0);
    try (InMemoryPageStore pageStore = new InMemoryPageStore(options);
        BTreeStore store = new BTreeStore(pageStore, options)) {
      int keyCount = 16;
      for (int i = 0; i < keyCount; i++) {
        store.put(key(i), value(0));
      }

      int readerCount = 8;
      ExecutorService executor = Executors.newFixedThreadPool(readerCount + 1);
      CountDownLatch start = new CountDownLatch(1);
      AtomicBoolean writerDone = new AtomicBoolean(false);
      AtomicReference<Throwable> failure = new AtomicReference<>();

      List<Runnable> readers = new ArrayList<>();
      for (int reader = 0; reader < readerCount; reader++) {
        int readerId = reader;
        readers.add(
            () -> {
              await(start, failure);
              int iteration = 0;
              while (!writerDone.get() && failure.get() == null) {
                byte[] value = store.get(key((readerId + iteration) % keyCount));
                if (value == null || value.length != 64 || !allBytesEqual(value)) {
                  failure.compareAndSet(
                      null,
                      new AssertionError("Reader observed missing, torn, or malformed value"));
                  return;
                }
                iteration++;
              }
            });
      }

      readers.forEach(executor::submit);
      executor.submit(
          () -> {
            await(start, failure);
            try {
              for (int version = 1; version <= 300; version++) {
                store.put(key(version % keyCount), value(version));
              }
            } catch (Throwable throwable) {
              failure.compareAndSet(null, throwable);
            } finally {
              writerDone.set(true);
            }
          });

      start.countDown();
      executor.shutdown();

      assertThat(executor.awaitTermination(10, TimeUnit.SECONDS)).isTrue();
      assertThat(failure.get()).isNull();
      for (int i = 0; i < keyCount; i++) {
        byte[] value = store.get(key(i));
        assertThat(value).isNotNull();
        assertThat(value).hasSize(64);
        assertThat(allBytesEqual(value)).isTrue();
      }
    }
  }

  @Test
  void concurrentWritersInsertDisjointRangesWithoutLostUpdates() throws Exception {
    /*
     * Goal: verify the single-writer lock serializes competing put() calls without losing updates
     * or corrupting the tree while splits may occur.
     *
     * Flow: start several writer threads at the same time. Each writer inserts a disjoint key
     * range, so the final expected key set is deterministic even though commit order is not.
     *
     * Expected: all writer futures complete successfully and every inserted key is readable with
     * the value written by its owning writer.
     */
    BTreeOptions options = new BTreeOptions(256, ByteOrder.BIG_ENDIAN, 0);
    try (InMemoryPageStore pageStore = new InMemoryPageStore(options);
        BTreeStore store = new BTreeStore(pageStore, options)) {
      int writerCount = 4;
      int keysPerWriter = 45;
      ExecutorService executor = Executors.newFixedThreadPool(writerCount);
      CountDownLatch start = new CountDownLatch(1);
      List<Future<?>> futures = new ArrayList<>();

      for (int writer = 0; writer < writerCount; writer++) {
        int writerId = writer;
        futures.add(
            executor.submit(
                () -> {
                  start.await();
                  for (int i = 0; i < keysPerWriter; i++) {
                    store.put(key(writerId * 1_000 + i), value(writerId + 1));
                  }
                  return null;
                }));
      }

      start.countDown();
      for (Future<?> future : futures) {
        future.get(10, TimeUnit.SECONDS);
      }
      executor.shutdown();
      assertThat(executor.awaitTermination(1, TimeUnit.SECONDS)).isTrue();

      for (int writer = 0; writer < writerCount; writer++) {
        for (int i = 0; i < keysPerWriter; i++) {
          assertThat(store.get(key(writer * 1_000 + i))).isEqualTo(value(writer + 1));
        }
      }
    }
  }

  @Test
  void activeReaderSnapshotPreventsReuseOfRetiredRootPage() throws Exception {
    /*
     * Goal: verify delayed reclamation protects pages that an active reader snapshot could still
     * reach, even while writers continue to retire newer versions.
     *
     * Flow: start a real reader operation and pause it inside readNodePage() after it has entered
     * the snapshot. While that reader is paused, overwrite the key multiple times.
     *
     * Expected: the old root page is reported as pending retirement and is not reused as the new
     * root while the reader is active. After the reader is released, the read completes normally.
     */
    BTreeOptions options = new BTreeOptions(256, ByteOrder.BIG_ENDIAN, 0);
    try (BlockingNodeReadPageStore pageStore =
            new BlockingNodeReadPageStore(new InMemoryPageStore(options));
        BTreeStore store = new BTreeStore(pageStore, options)) {
      store.put(key(0), value(0));
      long oldRootPageId = pageStore.readHeader().rootPageId();

      pageStore.blockNextNodeRead(oldRootPageId);
      ExecutorService executor = Executors.newFixedThreadPool(2);
      Future<byte[]> reader = executor.submit(() -> store.get(key(0)));
      assertThat(pageStore.awaitBlockedNodeRead()).isTrue();

      store.put(key(0), value(1));
      store.put(key(0), value(2));

      assertThat(store.pendingRetiredPages()).extracting("pageId").contains(oldRootPageId);
      assertThat(pageStore.readHeader().rootPageId()).isNotEqualTo(oldRootPageId);

      pageStore.releaseBlockedNodeRead();
      assertThat(reader.get(1, TimeUnit.SECONDS)).isEqualTo(value(0));
      executor.shutdown();
      assertThat(executor.awaitTermination(1, TimeUnit.SECONDS)).isTrue();
    }
  }

  private static void await(CountDownLatch latch, AtomicReference<Throwable> failure) {
    try {
      latch.await();
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      failure.compareAndSet(null, e);
    }
  }

  private static boolean allBytesEqual(byte[] value) {
    for (int i = 1; i < value.length; i++) {
      if (value[i] != value[0]) {
        return false;
      }
    }
    return true;
  }

  private static byte[] key(int number) {
    return ("key-%02d".formatted(number)).getBytes(StandardCharsets.UTF_8);
  }

  private static byte[] value(int version) {
    byte[] value = new byte[64];
    java.util.Arrays.fill(value, (byte) version);
    return value;
  }

  private static final class BlockingWritePageStore implements PageStore {
    private final PageStore delegate;
    private final AtomicBoolean blockNextWrite = new AtomicBoolean();
    private final CountDownLatch writeBlocked = new CountDownLatch(1);
    private final CountDownLatch releaseWrite = new CountDownLatch(1);

    private BlockingWritePageStore(PageStore delegate) {
      this.delegate = delegate;
    }

    @Override
    public int pageSize() {
      return delegate.pageSize();
    }

    @Override
    public synchronized Header readHeader() {
      return delegate.readHeader();
    }

    @Override
    public synchronized void writeHeader(Header header) {
      delegate.writeHeader(header);
    }

    @Override
    public synchronized void writeRootPageId(long rootPageId) {
      delegate.writeRootPageId(rootPageId);
    }

    @Override
    public synchronized ByteBuffer readPage(long pageId) {
      return delegate.readPage(pageId);
    }

    @Override
    public ByteBuffer readNodePage(long pageId) {
      return delegate.readNodePage(pageId);
    }

    @Override
    public synchronized void writePage(long pageId, ByteBuffer page) {
      if (blockNextWrite.compareAndSet(true, false)) {
        writeBlocked.countDown();
        try {
          releaseWrite.await();
        } catch (InterruptedException e) {
          Thread.currentThread().interrupt();
          throw new BTreeException("Interrupted while blocking page write", e);
        }
      }
      delegate.writePage(pageId, page);
    }

    @Override
    public synchronized long pageCount() {
      return delegate.pageCount();
    }

    @Override
    public synchronized void ensurePageCount(long pageCount) {
      delegate.ensurePageCount(pageCount);
    }

    @Override
    public synchronized void force() {
      delegate.force();
    }

    @Override
    public synchronized void close() {
      delegate.close();
    }

    private void blockNextWrite() {
      blockNextWrite.set(true);
    }

    private boolean awaitBlockedWrite() throws InterruptedException {
      return writeBlocked.await(1, TimeUnit.SECONDS);
    }

    private void releaseBlockedWrite() {
      releaseWrite.countDown();
    }
  }

  private static final class BlockingRootHeaderPageStore implements PageStore {
    private final PageStore delegate;
    private final AtomicBoolean blockNextRootHeaderWrite = new AtomicBoolean();
    private final CountDownLatch rootHeaderWriteBlocked = new CountDownLatch(1);
    private final CountDownLatch releaseRootHeaderWrite = new CountDownLatch(1);
    private volatile long currentRootPageId;

    private BlockingRootHeaderPageStore(PageStore delegate) {
      this.delegate = delegate;
      this.currentRootPageId = delegate.readHeader().rootPageId();
    }

    @Override
    public int pageSize() {
      return delegate.pageSize();
    }

    @Override
    public synchronized Header readHeader() {
      return delegate.readHeader();
    }

    @Override
    public synchronized void writeHeader(Header header) {
      delegate.writeHeader(header);
      currentRootPageId = header.rootPageId();
    }

    @Override
    public synchronized void writeRootPageId(long rootPageId) {
      if (rootPageId != currentRootPageId && blockNextRootHeaderWrite.compareAndSet(true, false)) {
        rootHeaderWriteBlocked.countDown();
        try {
          releaseRootHeaderWrite.await();
        } catch (InterruptedException e) {
          Thread.currentThread().interrupt();
          throw new BTreeException("Interrupted while blocking root header write", e);
        }
      }
      delegate.writeRootPageId(rootPageId);
      currentRootPageId = rootPageId;
    }

    @Override
    public synchronized ByteBuffer readPage(long pageId) {
      return delegate.readPage(pageId);
    }

    @Override
    public ByteBuffer readNodePage(long pageId) {
      return delegate.readNodePage(pageId);
    }

    @Override
    public synchronized void writePage(long pageId, ByteBuffer page) {
      delegate.writePage(pageId, page);
    }

    @Override
    public synchronized long pageCount() {
      return delegate.pageCount();
    }

    @Override
    public synchronized void ensurePageCount(long pageCount) {
      delegate.ensurePageCount(pageCount);
    }

    @Override
    public synchronized void force() {
      delegate.force();
    }

    @Override
    public synchronized void close() {
      delegate.close();
    }

    private void blockNextRootHeaderWrite() {
      blockNextRootHeaderWrite.set(true);
    }

    private boolean awaitBlockedRootHeaderWrite() throws InterruptedException {
      return rootHeaderWriteBlocked.await(1, TimeUnit.SECONDS);
    }

    private void releaseBlockedRootHeaderWrite() {
      releaseRootHeaderWrite.countDown();
    }
  }

  private static final class BlockingNodeReadPageStore implements PageStore {
    private final PageStore delegate;
    private final AtomicBoolean blockNextNodeRead = new AtomicBoolean();
    private final CountDownLatch nodeReadBlocked = new CountDownLatch(1);
    private final CountDownLatch releaseNodeRead = new CountDownLatch(1);
    private volatile long blockedPageId;

    private BlockingNodeReadPageStore(PageStore delegate) {
      this.delegate = delegate;
    }

    @Override
    public int pageSize() {
      return delegate.pageSize();
    }

    @Override
    public synchronized Header readHeader() {
      return delegate.readHeader();
    }

    @Override
    public synchronized void writeHeader(Header header) {
      delegate.writeHeader(header);
    }

    @Override
    public synchronized void writeRootPageId(long rootPageId) {
      delegate.writeRootPageId(rootPageId);
    }

    @Override
    public synchronized ByteBuffer readPage(long pageId) {
      return delegate.readPage(pageId);
    }

    @Override
    public ByteBuffer readNodePage(long pageId) {
      if (blockNextNodeRead.compareAndSet(true, false) && pageId == blockedPageId) {
        nodeReadBlocked.countDown();
        try {
          releaseNodeRead.await();
        } catch (InterruptedException e) {
          Thread.currentThread().interrupt();
          throw new BTreeException("Interrupted while blocking node read", e);
        }
      }
      return delegate.readNodePage(pageId);
    }

    @Override
    public synchronized void writePage(long pageId, ByteBuffer page) {
      delegate.writePage(pageId, page);
    }

    @Override
    public synchronized long pageCount() {
      return delegate.pageCount();
    }

    @Override
    public synchronized void ensurePageCount(long pageCount) {
      delegate.ensurePageCount(pageCount);
    }

    @Override
    public synchronized void force() {
      delegate.force();
    }

    @Override
    public synchronized void close() {
      delegate.close();
    }

    private void blockNextNodeRead(long pageId) {
      blockedPageId = pageId;
      blockNextNodeRead.set(true);
    }

    private boolean awaitBlockedNodeRead() throws InterruptedException {
      return nodeReadBlocked.await(1, TimeUnit.SECONDS);
    }

    private void releaseBlockedNodeRead() {
      releaseNodeRead.countDown();
    }
  }
}
