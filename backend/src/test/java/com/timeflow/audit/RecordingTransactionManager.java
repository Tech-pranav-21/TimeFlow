package com.timeflow.audit;

import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;

import java.util.ArrayList;
import java.util.List;

/**
 * Test-only {@link PlatformTransactionManager} that touches no database. It records which propagation
 * behaviour each transaction was requested with, and - to stand in for the transaction every controller
 * method runs in (ControllerTransactionsConfig) - refuses {@code MANDATORY} unless {@link #outerActive}
 * is set, exactly as a real transaction manager does when there is nothing to join.
 *
 * <p>Real transaction semantics (an independent transaction surviving the caller's rollback, a joined
 * one rolling back with it) are proven against real PostgreSQL in PostgresAuditLogTest.
 */
public class RecordingTransactionManager implements PlatformTransactionManager {

  public final List<Integer> propagations = new ArrayList<>();
  public volatile boolean outerActive = true;

  @Override
  public TransactionStatus getTransaction(TransactionDefinition definition) {
    int propagation = definition == null ? TransactionDefinition.PROPAGATION_REQUIRED : definition.getPropagationBehavior();
    synchronized (propagations) {
      propagations.add(propagation);
    }
    if (propagation == TransactionDefinition.PROPAGATION_MANDATORY && !outerActive) {
      throw new IllegalTransactionStateException("No existing transaction found for transaction marked with propagation 'mandatory'");
    }
    return new SimpleTransactionStatus(propagation == TransactionDefinition.PROPAGATION_REQUIRES_NEW);
  }

  @Override
  public void commit(TransactionStatus status) {
  }

  @Override
  public void rollback(TransactionStatus status) {
  }

  public List<Integer> propagationsSnapshot() {
    synchronized (propagations) {
      return List.copyOf(propagations);
    }
  }
}
