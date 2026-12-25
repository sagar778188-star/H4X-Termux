package com.h4x.assistant.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.h4x.assistant.ui.settings.CodePreviewActivity
import com.h4x.assistant.ui.theme.LocalH4XPalette

private sealed class RichSegment {
    data class Plain(val text: String) : RichSegment()
    data class Code(val lang: String, val body: String) : RichSegment()
}

private val CODE_FENCE_REGEX = Regex("```([a-zA-Z0-9_+#.-]*)\\r?\\n([\\s\\S]*?)(```|$)")

private fun parseRichSegments(raw: String): List<RichSegment> {
    if (!raw.contains("```")) return listOf(RichSegment.Plain(raw))
    val out = mutableListOf<RichSegment>()
    var cursor = 0
    for (m in CODE_FENCE_REGEX.findAll(raw)) {
        if (m.range.first > cursor) {
            val before = raw.substring(cursor, m.range.first).trim()
            if (before.isNotEmpty()) out.add(RichSegment.Plain(before))
        }
        val lang = m.groupValues[1].trim().ifBlank { "code" }
        val body = m.groupValues[2].trimEnd()
        if (body.isNotEmpty()) out.add(RichSegment.Code(lang, body))
        cursor = m.range.last + 1
    }
    if (cursor < raw.length) {
        val after = raw.substring(cursor).trim()
        if (after.isNotEmpty()) out.add(RichSegment.Plain(after))
    }
    return if (out.isEmpty()) listOf(RichSegment.Plain(raw)) else out
}

/**
 * Renders normal prose alongside crisp dark monospace code cards with a language badge,
 * 1-tap Copy button, and 1-tap Preview button for HTML/CSS/JS/SVG snippets.
 */
@Composable
fun RichCodeText(
    text: String,
    textStyle: TextStyle,
    textColor: Color,
    textAlign: TextAlign = TextAlign.Start,
    modifier: Modifier = Modifier,
    previewTitle: String = "Code Preview"
) {
    val segments = remember(text) { parseRichSegments(text) }
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        segments.forEach { seg ->
            when (seg) {
                is RichSegment.Plain -> {
                    Text(
                        text = seg.text,
                        style = textStyle,
                        color = textColor,
                        textAlign = textAlign,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                is RichSegment.Code -> {
                    CodeBlockCard(
                        lang = seg.lang,
                        code = seg.body,
                        previewTitle = previewTitle
                    )
                }
            }
        }
    }
}

@Composable
fun CodeBlockCard(
    lang: String,
    code: String,
    previewTitle: String = "Code Preview",
    modifier: Modifier = Modifier
) {
    val palette = LocalH4XPalette.current
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current
    var copied by remember(code) { mutableStateOf(false) }
    val canPreview = remember(lang, code) { CodePreviewActivity.isPreviewable(code, lang) }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(Color(0xD90A0F18))
            .border(1.dp, Color(0x444CF0FF), RoundedCornerShape(12.dp))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(Color(0x99111827))
                .padding(horizontal = 12.dp, vertical = 7.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = lang.lowercase(),
                style = TextStyle(
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold
                ),
                color = palette.accentCyan
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (canPreview) {
                    Text(
                        text = "Preview",
                        style = TextStyle(
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        ),
                        color = palette.success,
                        modifier = Modifier
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null
                            ) { CodePreviewActivity.launch(context, previewTitle, code) }
                    )
                }
                Text(
                    text = if (copied) "Copied!" else "Copy",
                    style = TextStyle(
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    ),
                    color = if (copied) palette.success else palette.primary,
                    modifier = Modifier
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) {
                            clipboard.setText(AnnotatedString(code))
                            copied = true
                        }
                )
            }
        }
        Text(
            text = code,
            style = TextStyle(
                fontFamily = FontFamily.Monospace,
                fontSize = 12.sp,
                lineHeight = 17.sp
            ),
            color = Color(0xFFE6EDF3),
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 10.dp)
        )
    }
}
