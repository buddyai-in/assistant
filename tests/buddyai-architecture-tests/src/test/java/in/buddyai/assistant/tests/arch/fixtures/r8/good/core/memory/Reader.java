package in.buddyai.assistant.tests.arch.fixtures.r8.good.core.memory;

import in.buddyai.assistant.tests.arch.fixtures.r8.good.core.storage.LockdownSwitch;

/** Architecture-rule fixture; never used at runtime. */
public final class Reader {
  boolean locked(LockdownSwitch s) { return s.isLockedDown(); }
}
