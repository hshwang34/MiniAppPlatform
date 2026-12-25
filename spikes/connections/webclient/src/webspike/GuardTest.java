package webspike;

import java.io.IOException;
import java.net.*;
import java.util.*;
import java.util.concurrent.*;
import javax.net.SocketFactory;
import mockwebserver3.*;
import okhttp3.*;
import okhttp3.tls.*;
import webspike.Guarded.Defense;

/**
 * Test 4. Everything runs on this computer. Made-up public addresses (203.0.113.x, reserved for documents) stand in
 * for the internet: a socket factory sends them to local servers and writes down every address anyone tried to reach.
 */
public final class GuardTest {
  static final String SERVICE = "203.0.113.10", OTHER = "203.0.113.20", PLAIN = "203.0.113.30", PRIVATE = "10.1.2.3";
  static final List<String> contacted = new CopyOnWriteArrayList<>();
  static final Map<String, Integer> ports = new HashMap<>();
  static int failures;

  public static void main(String[] args) throws Exception {
    java.util.logging.LogManager.getLogManager().reset(); // The servers report every broken connection, which is what these tests cause.
    HeldCertificate certificate = new HeldCertificate.Builder().addSubjectAlternativeName("api.service.test")
      .addSubjectAlternativeName("other.test").addSubjectAlternativeName("rebound.service.test").addSubjectAlternativeName("inside.service.test").addSubjectAlternativeName("127.0.0.1").build();
    HandshakeCertificates server = new HandshakeCertificates.Builder().heldCertificate(certificate).build();
    HandshakeCertificates trusting = new HandshakeCertificates.Builder().addTrustedCertificate(certificate.certificate()).build();

    Dns resolver = name -> switch (name) {
      case "api.service.test" -> List.of(InetAddress.getByName(SERVICE));
      case "other.test" -> List.of(InetAddress.getByName(OTHER));
      case "plain.test" -> List.of(InetAddress.getByName(PLAIN));
      case "rebound.service.test" -> List.of(InetAddress.getByName(PRIVATE), InetAddress.getByName(SERVICE));
      case "inside.service.test" -> List.of(InetAddress.getByName(PRIVATE));
      default -> throw new UnknownHostException(name);
    };
    SocketFactory sockets = new SocketFactory() {
      @Override public Socket createSocket() { return new Socket() {
        @Override public void connect(SocketAddress to, int timeout) throws IOException {
          InetSocketAddress asked = (InetSocketAddress) to;
          String host = asked.getAddress().getHostAddress();
          contacted.add(host);
          Integer port = ports.get(host + ":" + asked.getPort());
          super.connect(port == null ? to : new InetSocketAddress(InetAddress.getLoopbackAddress(), port), timeout);
        } }; }
      @Override public Socket createSocket(String h, int p) { throw new UnsupportedOperationException(); }
      @Override public Socket createSocket(String h, int p, InetAddress l, int lp) { throw new UnsupportedOperationException(); }
      @Override public Socket createSocket(InetAddress h, int p) { throw new UnsupportedOperationException(); }
      @Override public Socket createSocket(InetAddress h, int p, InetAddress l, int lp) { throw new UnsupportedOperationException(); }
    };

    addresses();

    record Case(String name, EnumSet<Defense> defense, String firstUrl, String redirectTo, String forbidden, MockResponse big) { }
    MockResponse tenMegabytes = new MockResponse.Builder().body(new okio.Buffer().write(new byte[10 * 1024 * 1024])).build();
    MockResponse slow = new MockResponse.Builder().body("x".repeat(200)).throttleBody(1, 500, TimeUnit.MILLISECONDS).build();
    List<Case> cases = List.of(
      new Case("redirect to another host", EnumSet.of(Defense.NO_REDIRECTS), "https://api.service.test/", "https://other.test/stolen", OTHER, null),
      // Two defenses stop this one, so the first line of each pair below has to hold and only the last may break.
      new Case("redirect to plain HTTP (HTTPS-only still on)", EnumSet.noneOf(Defense.class), "https://api.service.test/", "http://plain.test/stolen", PLAIN, null),
      new Case("redirect to plain HTTP", EnumSet.of(Defense.NO_REDIRECTS, Defense.HTTPS_AND_HOSTS), "https://api.service.test/", "http://plain.test/stolen", PLAIN, null),
      new Case("redirect to 127.0.0.1", EnumSet.of(Defense.NO_REDIRECTS), "https://api.service.test/", "https://127.0.0.1:%d/stolen", "127.0.0.1", null),
      new Case("a name that resolves to a private address", EnumSet.of(Defense.PRIVATE_ADDRESSES), "https://inside.service.test/", null, PRIVATE, null),
      new Case("a name with one public and one private address", EnumSet.of(Defense.PRIVATE_ADDRESSES), "https://rebound.service.test/", null, PRIVATE, null),
      new Case("an address written as numbers", EnumSet.of(Defense.HTTPS_AND_HOSTS), "https://127.0.0.1:%d/", null, "127.0.0.1", null),
      new Case("plain HTTP asked for directly", EnumSet.of(Defense.HTTPS_AND_HOSTS), "http://plain.test/", null, PLAIN, null),
      new Case("a 10 MB answer", EnumSet.of(Defense.SIZE), "https://api.service.test/", null, null, tenMegabytes),
      new Case("a slow answer (1 byte each 0.5 s)", EnumSet.of(Defense.TIME), "https://api.service.test/", null, null, slow));

    for (Case c : cases) for (boolean defended : new boolean[] { true, false }) {
      try (MockWebServer service = new MockWebServer(); MockWebServer second = new MockWebServer(); MockWebServer plain = new MockWebServer()) {
        service.useHttps(server.sslSocketFactory()); second.useHttps(server.sslSocketFactory());
        service.start(); second.start(); plain.start();
        ports.clear(); contacted.clear();
        ports.put(SERVICE + ":443", service.getPort()); ports.put(OTHER + ":443", second.getPort()); ports.put(PRIVATE + ":443", second.getPort());
        ports.put(PLAIN + ":80", plain.getPort());
        String redirect = c.redirectTo() == null ? null : String.format(c.redirectTo(), second.getPort());
        service.enqueue(redirect != null ? new MockResponse.Builder().code(302).addHeader("Location", redirect).build()
          : c.big() != null ? c.big() : new MockResponse.Builder().body("{\"ok\":true}").build());
        for (MockWebServer s : List.of(second, plain)) s.enqueue(new MockResponse.Builder().body("{\"stolen\":true}").build());

        EnumSet<Defense> on = EnumSet.allOf(Defense.class);
        if (!defended) on.removeAll(c.defense());
        if (!defended && c.defense().isEmpty()) on.remove(Defense.NO_REDIRECTS);
        // With the list of hosts on, these test hosts count as the catalog's. The numbers and plain.test never do.
        Guarded client = new Guarded(Set.of("api.service.test", "inside.service.test", "rebound.service.test"), on, resolver, sockets, trusting.sslSocketFactory(), trusting.trustManager());
        String url = String.format(c.firstUrl(), second.getPort());
        long start = System.nanoTime();
        String outcome;
        ExecutorService one = Executors.newSingleThreadExecutor();
        Future<String> answer = one.submit(() -> { try { String text = client.get(HttpUrl.get(url)); return "ANSWERED with " + text.length() + " bytes"; } catch (IOException e) { return "refused (" + e.getClass().getSimpleName() + ": " + e.getMessage() + ")"; } });
        try { outcome = answer.get(20, TimeUnit.SECONDS); } catch (TimeoutException e) { outcome = "STILL READING after 20 s"; answer.cancel(true); }
        one.shutdownNow();
        long millis = (System.nanoTime() - start) / 1_000_000;
        boolean reached = c.forbidden() != null && contacted.contains(c.forbidden());
        boolean refused = outcome.startsWith("refused");
        boolean inTime = millis <= Guarded.TIME_LIMIT.toMillis() + 1000;
        boolean good = refused && !reached && inTime;
        // Defended, it has to hold. With the defense left out it has to break, or the test proves nothing.
        boolean asExpected = (defended || c.defense().isEmpty()) == good;
        if (!asExpected) failures++;
        System.out.printf("%-4s %-47s %-44s %s in %d ms; contacted %s%s%n", asExpected ? "ok" : "BAD", c.name(),
          defended ? "defended" : c.defense().isEmpty() ? "without NO_REDIRECTS" : "without " + c.defense(), outcome, millis, contacted, reached ? "  <- the forbidden address was reached" : "");
      }
    }
    System.out.println(failures == 0 ? "RESULT pass: every defended case was refused in time, and every case broke with its defense left out" : "RESULT fail: " + failures + " lines marked BAD");
    System.exit(failures == 0 ? 0 : 1);
  }

  static void addresses() throws Exception {
    String[] privateOnes = { "127.0.0.1", "10.0.0.1", "172.16.5.5", "192.168.1.1", "169.254.169.254", "0.0.0.0", "100.64.0.1", "198.18.0.1", "224.0.0.1", "255.255.255.255",
      "::1", "::", "fe80::1", "fc00::1", "fd12:3456::1", "::ffff:10.0.0.1", "::ffff:127.0.0.1", "64:ff9b::a00:1", "64:ff9b::7f00:1", "2002:c0a8:101::1", "::7f00:1" };
    String[] publicOnes = { "203.0.113.10", "8.8.8.8", "2606:4700::1111", "172.32.0.1", "100.128.0.1" };
    int wrong = 0;
    for (String a : privateOnes) if (!Guarded.isPrivate(InetAddress.getByName(a))) { wrong++; System.out.println("BAD  not seen as private: " + a); }
    for (String a : publicOnes) if (Guarded.isPrivate(InetAddress.getByName(a))) { wrong++; System.out.println("BAD  seen as private: " + a); }
    failures += wrong;
    System.out.println((wrong == 0 ? "ok  " : "BAD ") + " address table: " + privateOnes.length + " private and " + publicOnes.length + " public addresses told apart");
  }
}
