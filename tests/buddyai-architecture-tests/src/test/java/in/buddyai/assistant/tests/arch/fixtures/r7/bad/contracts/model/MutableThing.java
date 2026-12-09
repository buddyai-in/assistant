package in.buddyai.assistant.tests.arch.fixtures.r7.bad.contracts.model;

/** Architecture-rule fixture; never used at runtime. */
public class MutableThing {
  public String name;
  private int count;
  public void setCount(int count) { this.count = count; }
}

