/**
 * Immutable B-tree node value types and node-local helpers.
 *
 * <p>Node instances defensively copy byte-array content so callers cannot mutate stored keys or
 * values through object references.
 */
package com.example.ds.btree.node;
