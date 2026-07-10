package com.example.ds.btree;

import com.example.ds.btree.node.LeafNode;
import com.example.ds.btree.node.SplitResult;
import com.example.ds.btree.page.PageAllocator;
import com.example.ds.btree.serde.SizeEstimator;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

final class LeafNodeSplitter {
  private static final Logger log = LoggerFactory.getLogger(LeafNodeSplitter.class);

  private final BTreeOptions options;
  private final PageAllocator pageAllocator;
  private final NodePageRepository nodePages;
  private final SizeEstimator sizeEstimator;

  LeafNodeSplitter(
      BTreeOptions options,
      PageAllocator pageAllocator,
      NodePageRepository nodePages,
      SizeEstimator sizeEstimator) {
    this.options = BTreePreconditions.requireNonNull(options, "options");
    this.pageAllocator = BTreePreconditions.requireNonNull(pageAllocator, "pageAllocator");
    this.nodePages = BTreePreconditions.requireNonNull(nodePages, "nodePages");
    this.sizeEstimator = BTreePreconditions.requireNonNull(sizeEstimator, "sizeEstimator");
  }

  SplitResult split(List<byte[]> keys, List<byte[]> values) {
    SplitCandidate bestCandidate = null;
    for (int splitIndex = 1; splitIndex < keys.size(); splitIndex++) {
      List<byte[]> leftKeys = new ArrayList<>(keys.subList(0, splitIndex));
      List<byte[]> leftValues = new ArrayList<>(values.subList(0, splitIndex));
      List<byte[]> rightKeys = new ArrayList<>(keys.subList(splitIndex, keys.size()));
      List<byte[]> rightValues = new ArrayList<>(values.subList(splitIndex, values.size()));

      LeafNode leftCandidate = new LeafNode(1, leftKeys, leftValues);
      LeafNode rightCandidate = new LeafNode(1, rightKeys, rightValues);
      int leftSize = sizeEstimator.leafSize(leftCandidate);
      int rightSize = sizeEstimator.leafSize(rightCandidate);
      if (leftSize > options.pageSize() || rightSize > options.pageSize()) {
        continue;
      }

      SplitCandidate candidate =
          new SplitCandidate(leftKeys, leftValues, rightKeys, rightValues, Math.abs(leftSize - rightSize));
      if (bestCandidate == null || candidate.imbalanceBytes() < bestCandidate.imbalanceBytes()) {
        bestCandidate = candidate;
      }
    }

    if (bestCandidate == null) {
      throw new BTreeException("Updated leaf root cannot be split into two pages");
    }

    long leftPageId = pageAllocator.allocatePage();
    long rightPageId = pageAllocator.allocatePage();
    LeafNode left = new LeafNode(leftPageId, bestCandidate.leftKeys(), bestCandidate.leftValues());
    LeafNode right = new LeafNode(rightPageId, bestCandidate.rightKeys(), bestCandidate.rightValues());
    nodePages.write(leftPageId, left);
    nodePages.write(rightPageId, right);
    byte[] separator = bestCandidate.rightKeys().getFirst();
    log.info(
        "Split leaf into left page {} with {} keys and right page {} with {} keys; separator {}",
        leftPageId,
        bestCandidate.leftKeys().size(),
        rightPageId,
        bestCandidate.rightKeys().size(),
        BTreeLog.key(separator));
    return new SplitResult(separator, leftPageId, rightPageId);
  }

  private record SplitCandidate(
      List<byte[]> leftKeys,
      List<byte[]> leftValues,
      List<byte[]> rightKeys,
      List<byte[]> rightValues,
      int imbalanceBytes) {}
}
