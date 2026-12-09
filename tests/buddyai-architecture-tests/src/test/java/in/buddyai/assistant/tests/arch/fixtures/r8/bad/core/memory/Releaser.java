package in.buddyai.assistant.tests.arch.fixtures.r8.bad.core.memory;

import in.buddyai.assistant.tests.arch.fixtures.r8.bad.core.storage.LockdownSwitch;

/** Architecture-rule fixture; never used at runtime. */
public final class Releaser {
  void go(LockdownSwitch s) { s.release(); }
}
