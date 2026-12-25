# Reads the product's page rules out of PageGuard.kt and writes them as a Java class, so that the phone test runs a
# page under the rules the product really has, without changing or copying the product by hand.
import json, re, sys
source = open(sys.argv[1]).read()
headers = dict(re.findall(r'"([A-Za-z-]+)" to\s*"([^"]+)"', source))
policy = re.search(r'listOf\((.*?)\)\.joinToString\("; "\)', source, re.S).group(1)
headers["Content-Security-Policy"] = "; ".join(re.findall(r'"([^"]+)"', policy))
script = re.search(r'const val START_SCRIPT = """(.*?)"""', source, re.S).group(1)
pairs = ", ".join(f"{json.dumps(k)}, {json.dumps(v)}" for k, v in headers.items())
open(sys.argv[2], "w").write(f"""package dev.miniapp.connspike;
/** Made by product-rules.py from the product's PageGuard.kt. */
final class ProductRules {{
  static final java.util.Map<String, String> HEADERS = java.util.Map.of({pairs});
  static final String START_SCRIPT = {json.dumps(script)};
}}
""")
