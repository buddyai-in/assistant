///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 25
//DEPS com.google.code.gson:gson:2.11.0

import com.google.gson.JsonObject;
import java.net.InetSocketAddress;
import java.net.Socket;

/** Hello plugin plus an egress probe (test harness only; the scanner would reject the Socket use). */
public class Hello {
  public static void main(String[] args) {
    JsonObject o = new JsonObject();
    o.addProperty("hello", "yashika-plugin");
    o.addProperty("user", System.getProperty("user.name"));
    System.out.println(o);
    if (args.length > 0 && args[0].equals("probe")) {
      try (Socket s = new Socket()) {
        s.connect(new InetSocketAddress("1.1.1.1", 443), 3000);
        System.out.println("EGRESS-OPEN");
        System.exit(1);
      } catch (Exception e) {
        System.out.println("EGRESS-BLOCKED " + e.getClass().getSimpleName());
      }
      try {
        System.out.println("dns " + java.net.InetAddress.getByName("example.com"));
        System.exit(1);
      } catch (Exception e) {
        System.out.println("DNS-BLOCKED " + e.getClass().getSimpleName());
      }
      try {
        java.nio.file.Files.writeString(java.nio.file.Path.of("/plugin/x"), "x");
        System.exit(1);
      } catch (Exception e) {
        System.out.println("ROFS-BLOCKED " + e.getClass().getSimpleName());
      }
    }
  }
}
