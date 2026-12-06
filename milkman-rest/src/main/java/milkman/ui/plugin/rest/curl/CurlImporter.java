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
    var argumentList = Arrays.asList(args);

    String url = extractUrl(argumentList);
    String body = extractBody(argumentList);
    String method = extractMethod(argumentList, body);

    var request = new RestRequestContainer("New Request", url, method);
    var headerAspect = new RestHeaderAspect();
    var headers = extractHeaders(argumentList);
    if (!body.isEmpty() && headers.stream().noneMatch(h -> h.getName().equalsIgnoreCase("Content-Type"))) {
      // curl sends data as form data unless told otherwise
      headers.add(new HeaderEntry(UUID.randomUUID().toString(), "Content-Type", "application/x-www-form-urlencoded", true));
    }
    headerAspect.setEntries(headers);
    request.addAspect(headerAspect);

    var bodyAspect = new RestBodyAspect();
    bodyAspect.setBody(body);
    request.addAspect(bodyAspect);
    return request;
  }

  /**
   * Like curl, all data options are joined with '&amp;' in the order they are given.
   */
  private static String extractBody(List<String> argumentList) {
    List<String> parts = new LinkedList<>();
    for (int i = 1; i < argumentList.size() - 1; i++) {
      String argument = argumentList.get(i);
      if (DATA_OPTIONS.contains(argument)) {
        parts.add(argumentList.get(++i));
      } else if (DATA_URLENCODE_OPTION.equals(argument)) {
        parts.add(urlEncodeData(argumentList.get(++i)));
      } else if (takesValue(argument)) {
        i++;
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

  private static String extractMethod(List<String> argumentList, String body) {
    var values = getArgumentValues(argumentList, List.of("-X", "--request"));
    if (!values.isEmpty()) {
      return values.get(0);
    }
    if (argumentList.contains("-I") || argumentList.contains("--head")) {
      return "HEAD";
    }
    return body.isEmpty() ? "GET" : "POST";
  }

  private static String extractUrl(List<String> argumentList) {
    var values = getArgumentValues(argumentList, List.of("--url"));
    if (!values.isEmpty()) {
      return values.get(0);
    }
    for (int i = 1; i < argumentList.size(); i++) {
      String argument = argumentList.get(i);
      if (argument.startsWith("-") && argument.length() > 1) {
        if (takesValue(argument)) {
          i += 1;
        }
        continue;
      }
      return argument;
    }

    throw new IllegalArgumentException("Failed to extract url");
  }

  /**
   * Whether the option is followed by a separate value. Combined short flags like {@code -sSL}
   * take no value, unless the last one does (e.g. {@code -sX POST}).
   */
  private static boolean takesValue(String argument) {
    if (!argument.startsWith("-") || argument.length() < 2 || FLAGS_WITHOUT_VALUE.contains(argument)) {
      return false;
    }
    if (argument.startsWith("--") || argument.length() == 2) {
      return true;
    }
    for (int i = 1; i < argument.length(); i++) {
      if (!FLAGS_WITHOUT_VALUE.contains("-" + argument.charAt(i))) {
        // e.g. -XPOST carries its value inline, -sX takes the next argument
        return i == argument.length() - 1;
      }
    }
    return false;
  }

  static List<HeaderEntry> extractHeaders(List<String> arguments) {
    List<String> values = getArgumentValues(arguments, List.of("-H", "--header"));

    List<HeaderEntry> headers = new LinkedList<>();
    for (String header : values) {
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

  private static List<String> getArgumentValues(List<String> arguments, List<String> argumentNames) {
    List<String> values = new LinkedList<>();
    for (int i = 0; i < arguments.size(); i++) {
      String argument = arguments.get(i);
      if (argumentNames.contains(argument) && arguments.size() > i + 1) {
        values.add(arguments.get(i + 1));
      }
    }
    return values;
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
