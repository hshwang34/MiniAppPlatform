package webspike;

import java.io.IOException;
import java.net.*;
import java.time.Duration;
import java.util.*;
import javax.net.SocketFactory;
import javax.net.ssl.*;
import okhttp3.*;

/**
 * The guarded web client of brief 015, as a throwaway: OkHttp with everything switched off that could send a
 * request somewhere else. Each defense can be left out by name, only to show that its test can fail.
 */
final class Guarded {
  static final int MAX_BYTES = 64 * 1024;
  static final Duration TIME_LIMIT = Duration.ofSeconds(10);
  enum Defense { NO_REDIRECTS, PRIVATE_ADDRESSES, SIZE, TIME, HTTPS_AND_HOSTS }

  static final class Refused extends IOException { Refused(String why) { super(why); } }

  private final OkHttpClient client;
  private final Set<String> hosts;
  private final EnumSet<Defense> on;

  /** @param resolver and sockets are the computer's own in real use. Tests pass their own to stand in for the internet. */
  Guarded(Set<String> hosts, EnumSet<Defense> on, Dns resolver, SocketFactory sockets, SSLSocketFactory tls, X509TrustManager trust) {
    this.hosts = hosts; this.on = on;
    OkHttpClient.Builder b = new OkHttpClient.Builder()
      .proxy(Proxy.NO_PROXY).cookieJar(CookieJar.NO_COOKIES).cache(null).retryOnConnectionFailure(false)
      .socketFactory(sockets).sslSocketFactory(tls, trust)
      .connectTimeout(Duration.ofSeconds(5)).readTimeout(Duration.ofSeconds(5)).writeTimeout(Duration.ofSeconds(5));
    boolean redirects = !on.contains(Defense.NO_REDIRECTS);
    b.followRedirects(redirects).followSslRedirects(redirects);
    b.connectionSpecs(on.contains(Defense.HTTPS_AND_HOSTS) ? List.of(ConnectionSpec.MODERN_TLS) : List.of(ConnectionSpec.MODERN_TLS, ConnectionSpec.CLEARTEXT));
    b.callTimeout(on.contains(Defense.TIME) ? TIME_LIMIT : Duration.ZERO);
    b.dns(on.contains(Defense.PRIVATE_ADDRESSES) ? name -> {
      List<InetAddress> found = resolver.lookup(name);
      // One private address among several is enough to refuse: the client may pick any of them.
      for (InetAddress a : found) if (isPrivate(a)) throw new UnknownHostException(name + " resolves to a private address");
      return found;
    } : resolver);
    client = b.build();
  }

  /** The answer's text, or Refused. */
  String get(HttpUrl url) throws IOException {
    if (on.contains(Defense.HTTPS_AND_HOSTS)) {
      // OkHttp never asks the resolver about a host written as numbers, so the list of hosts is what stops those.
      if (!url.isHttps() || !hosts.contains(url.host()) || url.port() != 443) throw new Refused("not a service of the catalog: " + url.scheme() + "://" + url.host());
    }
    try (Response response = client.newCall(new Request.Builder().url(url).build()).execute()) {
      if (response.code() != 200) throw new Refused(response.isRedirect() ? "redirect" : "status " + response.code());
      okio.BufferedSource body = response.body().source();
      if (!on.contains(Defense.SIZE)) return body.readUtf8();
      if (body.request(MAX_BYTES + 1L)) throw new Refused("answer over " + MAX_BYTES + " bytes");
      return body.readUtf8();
    }
  }

  static boolean isPrivate(InetAddress a) {
    if (a.isAnyLocalAddress() || a.isLoopbackAddress() || a.isLinkLocalAddress() || a.isSiteLocalAddress() || a.isMulticastAddress()) return true;
    byte[] b = a.getAddress();
    if (b.length == 4) return isPrivate4(b[0] & 255, b[1] & 255, b[2] & 255);
    if ((b[0] & 0xfe) == 0xfc) return true; // fc00::/7, local IPv6
    boolean nat64 = b[0] == 0 && b[1] == 0x64 && (b[2] & 255) == 0xff && (b[3] & 255) == 0x9b;
    boolean sixToFour = b[0] == 0x20 && b[1] == 0x02;
    boolean compatible = true; for (int i = 0; i < 12; i++) compatible &= b[i] == 0;
    if (nat64 || compatible) return isPrivate4(b[12] & 255, b[13] & 255, b[14] & 255) || embeddedLocal(b, 12);
    if (sixToFour) return isPrivate4(b[2] & 255, b[3] & 255, b[4] & 255) || embeddedLocal(b, 2);
    return false;
  }

  private static boolean embeddedLocal(byte[] b, int at) {
    int first = b[at] & 255, second = b[at + 1] & 255;
    return first == 127 || first == 10 || (first == 172 && second >= 16 && second < 32) || (first == 192 && second == 168) || (first == 169 && second == 254);
  }

  /** What Java's own checks miss: this network, shared carrier addresses, protocol assignments, benchmarks, reserved. */
  private static boolean isPrivate4(int first, int second, int third) {
    return first == 0 || (first == 100 && second >= 64 && second < 128) || (first == 192 && second == 0 && third == 0)
      || (first == 198 && (second == 18 || second == 19)) || first >= 240;
  }
}
