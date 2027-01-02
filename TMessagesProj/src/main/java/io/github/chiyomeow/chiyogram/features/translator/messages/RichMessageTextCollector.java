package io.github.chiyomeow.chiyogram.features.translator.messages;

import org.telegram.tgnet.tl.TL_iv;
import org.telegram.tlgen.*;

import java.util.LinkedHashSet;
import java.util.Set;

/**
 * Pure-Java collector extracting translatable plain-text leaf segments from a Telegram
 * {@link TLGen_RichMessage} in stable encounter order, skipping preformatted code blocks and
 * non-translatable entities (mentions, hashtags, bot commands, emails, phones, URLs, bank cards).
 */
public final class RichMessageTextCollector {

    private RichMessageTextCollector() {
    }

    public static LinkedHashSet<String> collectPlainTexts(TLGen_RichMessage richMessage) {
        LinkedHashSet<String> texts = new LinkedHashSet<>();
        if (richMessage == null || richMessage.blocks == null) {
            return texts;
        }
        for (TL_iv.PageBlock block : richMessage.blocks) {
            collectBlock(block, texts);
        }
        return texts;
    }

    private static void collectCaption(TLGen_PageCaption caption, Set<String> out) {
        if (caption == null) {
            return;
        }
        collectRichText(caption.text, out);
        collectRichText(caption.credit, out);
    }

    private static void collectBlock(TL_iv.PageBlock block, Set<String> out) {
        if (block == null) {
            return;
        }
        if (block instanceof TL_iv.pageBlockPreformatted) {
            return;
        }
        if (block instanceof TL_iv.pageBlockBlockquote quote) {
            collectRichText(quote.text, out);
            return;
        }
        if (block instanceof TL_iv.pageBlockBlockquoteBlocks quoteBlocks) {
            if (quoteBlocks.blocks != null) {
                for (TL_iv.PageBlock child : quoteBlocks.blocks) {
                    collectBlock(child, out);
                }
            }
            return;
        }

        collectRichText(block.text, out);

        if (block instanceof TL_iv.pageBlockAuthorDate authorDate) {
            collectRichText(authorDate.author, out);
        } else if (block instanceof TL_iv.pageBlockList listBlock) {
            if (listBlock.items != null) {
                for (TLGen_PageListItem item : listBlock.items) {
                    if (item instanceof TLGen_PageListItem_pageListItemText textItem) {
                        collectRichText(textItem.text, out);
                    } else if (item instanceof TLGen_PageListItem_pageListItemBlocks blocksItem && blocksItem.blocks != null) {
                        for (TL_iv.PageBlock child : blocksItem.blocks) {
                            collectBlock(child, out);
                        }
                    }
                }
            }
        } else if (block instanceof TL_iv.pageBlockPullquote pullquote) {
            collectRichText(pullquote.caption, out);
        } else if (block instanceof TL_iv.pageBlockCover cover) {
            collectBlock(cover.cover, out);
        } else if (block instanceof TL_iv.pageBlockEmbedPost embedPost) {
            if (embedPost.blocks != null) {
                for (TL_iv.PageBlock child : embedPost.blocks) {
                    collectBlock(child, out);
                }
            }
            collectCaption(embedPost.caption, out);
        } else if (block instanceof TL_iv.pageBlockCollage collage) {
            if (collage.items != null) {
                for (TL_iv.PageBlock child : collage.items) {
                    collectBlock(child, out);
                }
            }
            collectCaption(collage.caption, out);
        } else if (block instanceof TL_iv.pageBlockSlideshow slideshow) {
            if (slideshow.items != null) {
                for (TL_iv.PageBlock child : slideshow.items) {
                    collectBlock(child, out);
                }
            }
            collectCaption(slideshow.caption, out);
        } else if (block instanceof TL_iv.pageBlockTable table) {
            collectRichText(table.title, out);
            if (table.rows != null) {
                for (TLGen_PageTableRow row : table.rows) {
                    if (row != null && row.cells != null) {
                        for (TLGen_PageTableCell cell : row.cells) {
                            if (cell != null) {
                                collectRichText(cell.text, out);
                            }
                        }
                    }
                }
            }
        } else if (block instanceof TL_iv.pageBlockOrderedList orderedList) {
            if (orderedList.items != null) {
                for (TLGen_PageListOrderedItem item : orderedList.items) {
                    if (item instanceof TLGen_PageListOrderedItem_pageListOrderedItemText textItem) {
                        collectRichText(textItem.text, out);
                    } else if (item instanceof TLGen_PageListOrderedItem_pageListOrderedItemBlocks blocksItem && blocksItem.blocks != null) {
                        for (TL_iv.PageBlock child : blocksItem.blocks) {
                            collectBlock(child, out);
                        }
                    }
                }
            }
        } else if (block instanceof TL_iv.pageBlockDetails details) {
            if (details.blocks != null) {
                for (TL_iv.PageBlock child : details.blocks) {
                    collectBlock(child, out);
                }
            }
            collectRichText(details.title, out);
        } else if (block instanceof TL_iv.pageBlockRelatedArticles related) {
            collectRichText(related.title, out);
        } else {
            collectCaption(block.caption, out);
        }
    }

    private static void collectRichText(TL_iv.RichText richText, Set<String> out) {
        if (richText == null
                || richText instanceof TL_iv.textEmpty
                || richText instanceof TL_iv.textEmail
                || richText instanceof TL_iv.textPhone
                || richText instanceof TL_iv.textMention
                || richText instanceof TL_iv.textHashtag
                || richText instanceof TL_iv.textBotCommand
                || richText instanceof TL_iv.textAutoUrl
                || richText instanceof TL_iv.textAutoEmail
                || richText instanceof TL_iv.textAutoPhone
                || richText instanceof TL_iv.textBankCard
                || richText instanceof TL_iv.textMentionName) {
            return;
        }
        if (richText instanceof TL_iv.textPlain plain) {
            if (plain.text != null && !plain.text.trim().isEmpty()) {
                out.add(plain.text);
            }
            return;
        }
        if (richText instanceof TL_iv.textConcat concat) {
            if (concat.texts != null) {
                for (TL_iv.RichText child : concat.texts) {
                    collectRichText(child, out);
                }
            }
            return;
        }
        collectRichText(richText.text, out);
    }
}
