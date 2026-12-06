package milkman.ui.plugin.rest.curl;

import javafx.scene.Node;
import lombok.SneakyThrows;
import lombok.extern.slf4j.Slf4j;
import milkman.domain.Workspace;
import milkman.ui.main.Toaster;
import milkman.ui.plugin.ImporterPlugin;
import milkman.ui.plugin.rest.domain.HeaderEntry;
import milkman.ui.plugin.rest.domain.RestBodyAspect;
import milkman.ui.plugin.rest.domain.RestHeaderAspect;
import milkman.ui.plugin.rest.domain.RestRequestContainer;
import milkman.ui.plugin.rest.postman.ImportControl;
import org.apache.commons.io.IOUtils;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.*;

@Slf4j
public class CurlImporter implements ImporterPlugin {

  private ImportControl importCtrl;

  @Override
  public String getName() {
    return "Curl";
  }

  @Override
  public Node getImportControls() {
    importCtrl = new ImportControl(false);
    return importCtrl;
  }

  /**
   * curl options that take no value. Every other option is assumed to take one,
   * which is what most curl options do.
   */
  private static final Set<String> FLAGS_WITHOUT_VALUE = Set.of(
      "-L", "--location", "--location-trusted",
      "--compressed", "--compressed-ssh",
      "-k", "--insecure",
      "-s", "--silent", "-S", "--show-error",
      "-v", "--verbose", "-i", "--include", "-I", "--head",
      "-f", "--fail", "--fail-with-body", "--fail-early",
      "-G", "--get", "-g", "--globoff", "-N", "--no-buffer",
      "-#", "--progress-bar", "-j", "--junk-session-cookies",
      "-0", "--http1.0", "--http1.1", "--http2", "--http2-prior-knowledge", "--http3", "--http3-only",
      "-1", "--tlsv1", "--tlsv1.0", "--tlsv1.1", "--tlsv1.2", "--tlsv1.3", "-2", "--sslv2", "-3", "--sslv3",
      "-4", "--ipv4", "-6", "--ipv6",
      "-l", "--list-only", "-n", "--netrc", "--netrc-optional",
      "-O", "--remote-name", "-J", "--remote-header-name", "-R", "--remote-time",
      "-p", "--proxytunnel", "-q", "--disable", "-B", "--use-ascii",
      "--anyauth", "--basic", "--digest", "--ntlm", "--negotiate",
      "--tcp-nodelay", "--tcp-fastopen", "--raw", "--tr-encoding", "--path-as-is",
      "--create-dirs", "--ssl", "--ssl-reqd", "--no-keepalive", "--no-sessionid", "--no-alpn", "--no-npn"
  );

  private static final List<String> DATA_OPTIONS = List.of("-d", "--data", "--data-ascii", "--data-binary", "--data-raw");
  private static final String DATA_URLENCODE_OPTION = "--data-urlencode";
  private static final List<String> NON_BASIC_AUTH_OPTIONS = List.of("--digest", "--ntlm", "--negotiate", "--anyauth");

  /**
   * An option with its value ({@code null} for flags) or, with a {@code null} name, a positional argument.
   */
  record Argument(String name, String value) {
    boolean is(String... names) {
      return is(Arrays.asList(names));
    }

    boolean is(Collection<String> names) {
      return name != null && names.contains(name);
    }
  }

  @Override
  @SneakyThrows
  public boolean importInto(Workspace workspace, Toaster toaster) {
    try {
      var command = IOUtils.toString(importCtrl.getInput());
      var request = parse(command);
      workspace.getOpenRequests().add(request);
      workspace.setActiveRequest(request);
      return true;
    } catch (RuntimeException e) {
      log.error("Failed to parse curl command", e);
      toaster.showToast("No valid curl command");
      return false;
    }
  }

  /**
   * Parses a curl command into a request.
   *
   * @throws IllegalArgumentException if the command is no valid curl command
   */
  static RestRequestContainer parse(String command) {
    var args = translateCommandline(command.trim());
    if (args.length < 2 || !args[0].equals("curl")) {
      throw new IllegalArgumentException("No valid curl command");
    }
    var arguments = normalize(Arrays.asList(args).subList(1, args.length));

    String url = extractUrl(arguments);
    String data = extractData(arguments);
    boolean dataInQuery = arguments.stream().anyMatch(a -> a.is("-G", "--get"));
    String body = dataInQuery ? "" : data;
    if (dataInQuery && !data.isEmpty()) {
      url += (url.contains("?") ? "&" : "?") + data;
    }
    String method = extractMethod(arguments, body);

    var request = new RestRequestContainer("New Request", url, method);
    var headerAspect = new RestHeaderAspect();
    var headers = extractHeaders(arguments);
    if (!body.isEmpty() && !hasHeader(headers, "Content-Type")) {
      // curl sends data as form data unless told otherwise
      headers.add(new HeaderEntry(UUID.randomUUID().toString(), "Content-Type", "application/x-www-form-urlencoded", true));
    }
    extractBasicAuth(arguments)
        .filter(auth -> !hasHeader(headers, "Authorization"))
        .ifPresent(auth -> headers.add(new HeaderEntry(UUID.randomUUID().toString(), "Authorization", auth, true)));
    headerAspect.setEntries(headers);
    request.addAspect(headerAspect);

    var bodyAspect = new RestBodyAspect();
    bodyAspect.setBody(body);
    request.addAspect(bodyAspect);
    return request;
  }

  /**
   * Splits the raw arguments into options with their values and positional arguments. Handles
   * separate values ({@code -X POST}), inline values ({@code -XPOST}, {@code --request=POST}) and
   * combined short flags ({@code -sSL}, {@code -sX POST}, {@code -sXPOST}).
   */
  static List<Argument> normalize(List<String> rawArguments) {
    List<Argument> arguments = new ArrayList<>();
    for (int i = 0; i < rawArguments.size(); i++) {
      String argument = rawArguments.get(i);
      String next = i + 1 < rawArguments.size() ? rawArguments.get(i + 1) : null;
      if (argument.startsWith("--")) {
        int eq = argument.indexOf('=');
        if (FLAGS_WITHOUT_VALUE.contains(argument)) {
          arguments.add(new Argument(argument, null));
        } else if (eq > 2) {
          arguments.add(new Argument(argument.substring(0, eq), argument.substring(eq + 1)));
        } else {
          arguments.add(new Argument(argument, next));
          i++;
        }
      } else if (argument.startsWith("-") && argument.length() > 1) {
        for (int c = 1; c < argument.length(); c++) {
          String option = "-" + argument.charAt(c);
          if (FLAGS_WITHOUT_VALUE.contains(option)) {
            arguments.add(new Argument(option, null));
          } else if (c < argument.length() - 1) {
            arguments.add(new Argument(option, argument.substring(c + 1)));
            break;
          } else {
            arguments.add(new Argument(option, next));
            i++;
          }
        }
      } else {
        arguments.add(new Argument(null, argument));
      }
    }
    return arguments;
  }

  /**
   * Like curl, all data options are joined with '&amp;' in the order they are given.
   */
  private static String extractData(List<Argument> arguments) {
    List<String> parts = new LinkedList<>();
    for (Argument argument : arguments) {
      if (argument.value() == null) {
        continue;
      }
      if (argument.is(DATA_OPTIONS)) {
        parts.add(argument.value());
      } else if (argument.is(DATA_URLENCODE_OPTION)) {
        parts.add(urlEncodeData(argument.value()));
      }
    }
    return String.join("&", parts);
  }

  /**
   * Mirrors curl's --data-urlencode: {@code content}, {@code =content} and {@code name=content}
   * have the content url-encoded. File references ({@code @file}, {@code name@file}) can't be
   * resolved and are kept as they are.
   */
  static String urlEncodeData(String data) {
    int eq = data.indexOf('=');
    int at = data.indexOf('@');
    if (at >= 0 && (eq < 0 || at < eq)) {
      return data;
    }
    if (eq < 0) {
      return encode(data);
    }
    String name = data.substring(0, eq);
    String content = encode(data.substring(eq + 1));
    return name.isEmpty() ? content : name + "=" + content;
  }

  private static String encode(String value) {
    return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
  }

  private static String extractMethod(List<Argument> arguments, String body) {
    var values = getArgumentValues(arguments, "-X", "--request");
    if (!values.isEmpty()) {
      return values.get(values.size() - 1);
    }
    if (arguments.stream().anyMatch(a -> a.is("-I", "--head"))) {
      return "HEAD";
    }
    return body.isEmpty() ? "GET" : "POST";
  }

  private static String extractUrl(List<Argument> arguments) {
    var values = getArgumentValues(arguments, "--url");
    if (!values.isEmpty()) {
      return values.get(0);
    }
    return arguments.stream()
        .filter(a -> a.name() == null)
        .map(Argument::value)
        .findFirst()
        .orElseThrow(() -> new IllegalArgumentException("Failed to extract url"));
  }

  /**
   * {@code -u user:password} becomes a basic-auth header. Without a password curl would prompt for
   * it, so an empty one is used. Other auth schemes can't be expressed as a static header.
   */
  private static Optional<String> extractBasicAuth(List<Argument> arguments) {
    var values = getArgumentValues(arguments, "-u", "--user");
    if (values.isEmpty() || arguments.stream().anyMatch(a -> a.is(NON_BASIC_AUTH_OPTIONS))) {
      return Optional.empty();
    }
    String credentials = values.get(values.size() - 1);
    if (!credentials.contains(":")) {
      credentials += ":";
    }
    return Optional.of("Basic " + Base64.getEncoder().encodeToString(credentials.getBytes(StandardCharsets.UTF_8)));
  }

  private static boolean hasHeader(List<HeaderEntry> headers, String name) {
    return headers.stream().anyMatch(h -> h.getName().equalsIgnoreCase(name));
  }

  private static List<HeaderEntry> extractHeaders(List<Argument> arguments) {
    List<HeaderEntry> headers = new LinkedList<>();
    for (String header : getArgumentValues(arguments, "-H", "--header")) {
      int firstColon = header.indexOf(':');
      if (firstColon >= 0) {
        String headerName = header.substring(0, firstColon).trim();
        if (headerName.equalsIgnoreCase("Host")) {
          continue;
        }
        String headerValue = header.substring(firstColon + 1).trim();
        headers.add(new HeaderEntry(UUID.randomUUID().toString(), headerName, headerValue, true));
      }
    }
    return headers;
  }

  private static List<String> getArgumentValues(List<Argument> arguments, String... names) {
    return arguments.stream()
        .filter(a -> a.is(names) && a.value() != null)
        .map(Argument::value)
        .toList();
  }


  /**
   * Crack a command line.
   * <p>
   * copied from https://github.com/apache/jmeter/blob/master/src/protocol/http/src/main/java/org/apache/jmeter/protocol/http/curl/BasicCurlParser.java
   *
   * @param toProcess the command line to process.
   * @return the command line broken into strings.
   * An empty or null toProcess parameter results in a zero sized array.
   */
  public static String[] translateCommandline(String toProcess) {
    if (toProcess == null || toProcess.isEmpty()) {
      //no command? no string
      return new String[0];
    }

    //remove continuations
    String input = toProcess.replaceAll("(?im)[\\^|\\\\]\\R", "");

    // parse with a simple finite state machine
    final int normal = 0;
    final int inQuote = 1;
    final int inDoubleQuote = 2;
    int state = normal;
    final StringTokenizer tok = new StringTokenizer(input, "\"\'\\ ", true);
    final ArrayList<String> result = new ArrayList<>();
    final StringBuilder current = new StringBuilder();
    boolean lastTokenHasBeenQuoted = false;
    boolean lastTokenHasBeenEscape = false;

    while (tok.hasMoreTokens()) {
      String nextTok = tok.nextToken();
      switch (state) {
        case inQuote:
          if ("\\".equals(nextTok)) {
            lastTokenHasBeenEscape = true;
          } else if ("\'".equals(nextTok)) {
            if (lastTokenHasBeenEscape) {
              lastTokenHasBeenEscape = false;
              current.append(nextTok);
            } else {
              lastTokenHasBeenQuoted = true;
              state = normal;
            }
          } else {
            current.append(nextTok);
          }
          break;
        case inDoubleQuote:
          if ("\\".equals(nextTok)) {
            lastTokenHasBeenEscape = true;
          } else if ("\"".equals(nextTok)) {
            if (lastTokenHasBeenEscape) {
              lastTokenHasBeenEscape = false;
              current.append(nextTok);
            } else {
              lastTokenHasBeenQuoted = true;
              state = normal;
            }
          } else {
            current.append(nextTok);
          }
          break;
        default:
          if ("\'".equals(nextTok)) {
            state = inQuote;
          } else if ("\"".equals(nextTok)) {
            state = inDoubleQuote;
          } else if (" ".equals(nextTok)) {
            if (lastTokenHasBeenQuoted || current.length() > 0) {
              result.add(current.toString());
              current.setLength(0);
            }
          } else {
            current.append(nextTok);
          }
          lastTokenHasBeenQuoted = false;
          break;
      }
    }
    if (lastTokenHasBeenQuoted || current.length() > 0) {
      result.add(current.toString());
    }
    if (state == inQuote || state == inDoubleQuote) {
      throw new IllegalArgumentException("unbalanced quotes in " + toProcess);
    }
    return result.toArray(new String[result.size()]);
  }
}
