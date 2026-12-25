package dev.miniapp.core

/** A small app with one data type, one reading tool and one changing tool. */
fun manifestText(
    id: String = "dev.miniapp.notes",
    name: String = "Notes",
    versionCode: Int = 1,
    access: String = """[{"capability":"records","reason":"Save your notes."}]""",
    tools: String = DEFAULT_TOOLS,
    formatVersion: Int = 1,
) = """
{
  "formatVersion": $formatVersion, "id": "$id", "name": "$name", "version": "1.0", "versionCode": $versionCode,
  "access": $access,
  "dataTypes": [{"name": "note", "title": "Note", "schema": {
    "type": "object", "properties": {"text": {"type": "string", "maxLength": 100}},
    "required": ["text"], "additionalProperties": false}}],
  "tools": $tools
}
"""

fun toolText(name: String, readOnly: Boolean, schema: String = """{"type":"object"}""") =
    """{"name":"$name","description":"A test tool.","inputSchema":$schema,"annotations":{"readOnlyHint":$readOnly}}"""

private val DEFAULT_TOOLS = "[" + toolText("read", readOnly = true) + "," + toolText(
    "add",
    readOnly = false,
    schema = """{"type":"object","properties":{"text":{"type":"string"}},"required":["text"]}""",
) + "]"
