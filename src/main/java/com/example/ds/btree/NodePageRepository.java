package com.example.ds.btree;

import com.example.ds.btree.node.Node;
import com.example.ds.btree.page.PageStore;
import com.example.ds.btree.serde.NodeCodec;
import java.nio.ByteBuffer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

final class NodePageRepository {
  private static final Logger log = LoggerFactory.getLogger(NodePageRepository.class);

  private final PageStore pageStore;
  private final BTreeOptions options;
  private final NodeCodec nodeCodec;

  NodePageRepository(PageStore pageStore, BTreeOptions options, NodeCodec nodeCodec) {
    this.pageStore = BTreePreconditions.requireNonNull(pageStore, "pageStore");
    this.options = BTreePreconditions.requireNonNull(options, "options");
    this.nodeCodec = BTreePreconditions.requireNonNull(nodeCodec, "nodeCodec");
  }

  Node read(long pageId) {
    Node node = nodeCodec.decode(pageStore.readNodePage(pageId), options, pageId);
    log.trace("Read {} page {}", node.getClass().getSimpleName(), pageId);
    return node;
  }

  void write(long pageId, Node node) {
    log.trace("Writing {} page {}", node.getClass().getSimpleName(), pageId);
    pageStore.writePage(pageId, encode(node));
  }

  ByteBuffer encode(Node node) {
    return nodeCodec.encode(node, options);
  }
}
