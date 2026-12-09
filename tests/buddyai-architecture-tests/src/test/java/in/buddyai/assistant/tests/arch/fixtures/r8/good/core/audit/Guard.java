package in.buddyai.assistant.tests.arch.fixtures.r8.good.core.audit;

import in.buddyai.assistant.tests.arch.fixtures.r8.good.core.storage.LockdownSwitch;

/** Architecture-rule fixture; never used at runtime. */
public final class Guard {
  void ack(LockdownSwitch s) { s.release(); }
}
