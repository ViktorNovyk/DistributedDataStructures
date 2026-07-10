package com.example.ds.btree;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.ds.btree.page.MMapPageStore;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class BTreeMMapConcurrencyTest {
  @TempDir Path tempDir;

  @Test
  void concurrentReadersAndWriterWorkWithMMapBackendAndReopen() throws Exception {
    /*
     * Goal: verify the real mmap backend preserves complete reads during ordinary concurrent
     * reader/writer activity and leaves a reopenable file afterward.
     *
     * Flow: preload fixed keys, run many reader threads over those keys while one writer repeatedly
     * upserts them, then close and reopen the file.
     *
     * Expected: readers never observe missing/torn/malformed values, and the reopened store can
     * read every key with a complete fixed-width value.
     */
    BTreeOptions options = new BTreeOptions(512, ByteOrder.BIG_ENDIAN, 0);
    Path path = tempDir.resolve("concurrent.db");
    int keyCount = 16;

    try (BTreeStore store = new BTreeStore(new MMapPageStore(path, options), options)) {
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
              for (int version = 1; version <= 250; version++) {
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

      assertThat(executor.awaitTermination(15, TimeUnit.SECONDS)).isTrue();
      assertThat(failure.get()).isNull();
    }

    try (BTreeStore reopened = new BTreeStore(new MMapPageStore(path, options), options)) {
      for (int i = 0; i < keyCount; i++) {
        byte[] value = reopened.get(key(i));
        assertThat(value).isNotNull();
        assertThat(value).hasSize(64);
        assertThat(allBytesEqual(value)).isTrue();
      }
    }
  }

  @Test
  void readersSurviveMMapRemapsDuringGrowth() throws Exception {
    /*
     * Goal: stress the volatile mmap snapshot path. File growth remaps the store, and readers must
     * keep using a stable mapping snapshot instead of failing on stale size or malformed pages.
     *
     * Flow: preload stable keys, then insert many new keys with a small page size so the mmap file
     * repeatedly extends/remaps while reader threads continuously read the stable keys.
     *
     * Expected: readers only see complete stable values, the writer finishes without remap-related
     * exceptions, and the final/reopened tree contains both stable and newly inserted keys.
     */
    BTreeOptions options = new BTreeOptions(256, ByteOrder.BIG_ENDIAN, 0);
    Path path = tempDir.resolve("remap-race.db");
    int stableKeyCount = 8;
    int insertedKeyCount = 220;

    try (BTreeStore store = new BTreeStore(new MMapPageStore(path, options), options)) {
      for (int i = 0; i < stableKeyCount; i++) {
        store.put(key(i), value(0));
      }

      int readerCount = 6;
      ExecutorService executor = Executors.newFixedThreadPool(readerCount + 1);
      CountDownLatch start = new CountDownLatch(1);
      AtomicBoolean writerDone = new AtomicBoolean(false);
      AtomicReference<Throwable> failure = new AtomicReference<>();

      for (int reader = 0; reader < readerCount; reader++) {
        int readerId = reader;
        executor.submit(
            () -> {
              await(start, failure);
              int iteration = 0;
              while (!writerDone.get() && failure.get() == null) {
                byte[] value = store.get(key((readerId + iteration) % stableKeyCount));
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

      executor.submit(
          () -> {
            await(start, failure);
            try {
              for (int i = 0; i < insertedKeyCount; i++) {
                store.put(key(10_000 + i), value(i + 1));
              }
            } catch (Throwable throwable) {
              failure.compareAndSet(null, throwable);
            } finally {
              writerDone.set(true);
            }
          });

      start.countDown();
      executor.shutdown();

      assertThat(executor.awaitTermination(20, TimeUnit.SECONDS)).isTrue();
      assertThat(failure.get()).isNull();
      for (int i = 0; i < stableKeyCount; i++) {
        assertThat(store.get(key(i))).isEqualTo(value(0));
      }
      for (int i = 0; i < insertedKeyCount; i++) {
        assertThat(store.get(key(10_000 + i))).isEqualTo(value(i + 1));
      }
    }

    try (BTreeStore reopened = new BTreeStore(new MMapPageStore(path, options), options)) {
      for (int i = 0; i < stableKeyCount; i++) {
        assertThat(reopened.get(key(i))).isEqualTo(value(0));
      }
      for (int i = 0; i < insertedKeyCount; i++) {
        assertThat(reopened.get(key(10_000 + i))).isEqualTo(value(i + 1));
      }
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
}
