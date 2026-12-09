package org.multipaz.wallet.android.ui.verification

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import org.multipaz.compose.decodeImage
import org.multipaz.compose.items.SegmentedItemHeadingAndContent
import org.multipaz.compose.items.SegmentedItemHeadingAndText
import org.multipaz.wallet.client.verification.display.DisplayNode

/**
 * Shows a top-level [DisplayNode] as an item of a segmented list.
 *
 * Fields are shown as a heading and a text, and groups as a heading followed by their children as nested key-value
 * rows, each nesting level indented and marked with a line on the left.
 *
 * @param node the node to show.
 * @param modifier the modifier of the item.
 * @param showChevron whether to show a chevron, for instance when the item can be clicked.
 */
@Composable
fun DisplayNodeItem(
    node: DisplayNode,
    modifier: Modifier = Modifier,
    showChevron: Boolean = false
) {
    when (node) {
        is DisplayNode.Field -> SegmentedItemHeadingAndText(
            heading = node.label,
            text = node.value,
            modifier = modifier,
            showChevron = showChevron
        )
        is DisplayNode.Group -> SegmentedItemHeadingAndContent(
            heading = node.label,
            content = { NestedNodes(node.children) },
            modifier = modifier,
            showChevron = showChevron
        )
        is DisplayNode.Image -> SegmentedItemHeadingAndContent(
            heading = node.label,
            content = { DisplayImage(node) },
            modifier = modifier,
            showChevron = showChevron
        )
    }
}

@Composable
private fun NestedNodes(nodes: List<DisplayNode>) {
    Column(
        modifier = Modifier.padding(top = 4.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        nodes.forEach { node ->
            when (node) {
                is DisplayNode.Field -> NestedField(node)
                is DisplayNode.Group -> {
                    Text(
                        text = node.label,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    val lineColor = MaterialTheme.colorScheme.outlineVariant
                    Column(
                        modifier = Modifier
                            .drawBehind {
                                drawLine(lineColor, Offset(0f, 0f), Offset(0f, size.height), strokeWidth = 2.dp.toPx())
                            }
                            .padding(start = 12.dp)
                    ) {
                        NestedNodes(node.children)
                    }
                }
                is DisplayNode.Image -> {
                    Text(
                        text = node.label,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    DisplayImage(node)
                }
            }
        }
    }
}

@Composable
private fun NestedField(field: DisplayNode.Field) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            modifier = Modifier.weight(0.4f),
            text = field.label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        SelectionContainer(modifier = Modifier.weight(0.6f)) {
            Text(
                text = field.value,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
        }
    }
}

@Composable
private fun DisplayImage(image: DisplayNode.Image) {
    val bitmap = remember(image) { runCatching { decodeImage(image.encoded.toByteArray()) }.getOrNull() }
    if (bitmap != null) {
        Image(
            modifier = Modifier.padding(top = 4.dp).heightIn(max = 160.dp),
            bitmap = bitmap,
            contentDescription = image.label,
            contentScale = ContentScale.Fit
        )
    }
}
