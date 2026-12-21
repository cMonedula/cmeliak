package sk.cmeliak.app.system

import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

class WidgetLayoutRemoteViewsTest {

    private val allowedRemoteViewTags = setOf(
        "LinearLayout",
        "FrameLayout",
        "RelativeLayout",
        "GridLayout",
        "TextView",
        "ImageView",
        "ImageButton",
        "Button",
        "ProgressBar",
        "Chronometer",
        "AnalogClock",
        "CheckBox",
        "Switch",
        "RadioButton",
        "RadioGroup",
        "ListView",
        "GridView",
        "ViewFlipper",
        "ViewStub",
        "StackView",
        "AdapterViewFlipper"
    )

    @Test
    fun allWidgetLayoutsContainOnlyRemoteViewAllowedTags() {
        val resDir = listOf(File("src/main/res"), File("app/src/main/res"))
            .firstOrNull { it.isDirectory }
            ?: error("Could not locate src/main/res directory")

        val widgetFiles = listOf("layout", "layout-night")
            .map { File(resDir, it) }
            .filter { it.isDirectory }
            .flatMap { dir ->
                dir.listFiles { f -> f.isFile && f.name.startsWith("widget_") && f.name.endsWith(".xml") }
                    ?.toList()
                    .orEmpty()
            }
            .sortedBy { it.path }

        assertTrue(
            "Expected at least 6 widget layout files, found ${widgetFiles.size}",
            widgetFiles.size >= 6
        )

        val dbf = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = false
        }
        val builder = dbf.newDocumentBuilder()
        val violations = mutableListOf<String>()

        for (file in widgetFiles) {
            val doc = builder.parse(file)
            val nodes = doc.getElementsByTagName("*")
            for (i in 0 until nodes.length) {
                val el = nodes.item(i) as? Element ?: continue
                if (el.tagName !in allowedRemoteViewTags) {
                    violations += "${file.parentFile?.name.orEmpty()}/${file.name}: unsupported tag <${el.tagName}>"
                }
            }
        }

        assertTrue(
            "Widget layouts contain tags not allowed in RemoteViews:\n${violations.joinToString("\n")}",
            violations.isEmpty()
        )
    }
}
