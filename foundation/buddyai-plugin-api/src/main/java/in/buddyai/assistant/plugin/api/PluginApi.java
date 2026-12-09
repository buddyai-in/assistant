package in.buddyai.assistant.plugin.api;

/**
 * Marker for the plugin API generation. A JPMS module cannot export an empty package, so this is the
 * only type of the P0 skeleton; real API arrives later through reviewed ADRs.
 */
public final class PluginApi {
  /** Bumped on any incompatible change of this module's API. */
  public static final int VERSION = 1;

  private PluginApi() {}
}
