import org.drinkless.tdlib.Client;
import org.drinkless.tdlib.TdApi;

/** Loads libtdjni and runs two synchronous TDLib requests. No network, no account, no api_id. */
public class LoadCheck {
  public static void main(String[] args) throws Exception {
    System.load(args[0]);
    Client.execute(new TdApi.SetLogVerbosityLevel(0));
    TdApi.Object v = Client.execute(new TdApi.GetOption("version"));
    System.err.println("tdlib version option: " + ((TdApi.OptionValueString) v).value);
    // Typed object construction, i.e. the shape the JNI client would hand to an update handler.
    TdApi.UpdateNewMessage u = new TdApi.UpdateNewMessage();
    System.err.println("TdApi class loaded: " + u.getClass().getName() + " constructor=" + u.getConstructor());
    // Synchronous JSON-ish text-level request that proves the native binding round-trips.
    TdApi.Object t = Client.execute(new TdApi.GetTextEntities("see https://example.org @bob"));
    System.err.println("getTextEntities -> " + t.getClass().getSimpleName());
  }
}
