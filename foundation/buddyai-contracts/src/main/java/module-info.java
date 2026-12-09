/** BuddyAI public contracts: value types, enums, sealed events and surface ports. */
module in.buddyai.assistant.contracts {
  requires transitive in.buddyai.assistant.common;
  requires transitive com.fasterxml.jackson.annotation;
  requires static org.jspecify;

  exports in.buddyai.assistant.contracts.trust;
  exports in.buddyai.assistant.contracts.risk;
  exports in.buddyai.assistant.contracts.capability;
  exports in.buddyai.assistant.contracts.tool;
  exports in.buddyai.assistant.contracts.plugin;
  exports in.buddyai.assistant.contracts.approval;
  exports in.buddyai.assistant.contracts.event;
  exports in.buddyai.assistant.contracts.port;

  // ApprovalBinding has a package-private @JsonCreator (mandatory "v" member).
  opens in.buddyai.assistant.contracts.approval to tools.jackson.databind;
}
