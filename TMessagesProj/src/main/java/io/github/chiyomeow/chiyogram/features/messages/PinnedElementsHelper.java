package io.github.chiyomeow.chiyogram.features.messages;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.json.JSONTokener;
import org.telegram.ui.Components.Reactions.ReactionsLayoutInBubble;

import java.util.ArrayList;

public final class PinnedElementsHelper {

    private PinnedElementsHelper() {
    }

    public static ArrayList<ReactionsLayoutInBubble.VisibleReaction> getFavoriteReactions(boolean isChannel) {
        ArrayList<ReactionsLayoutInBubble.VisibleReaction> reactions = new ArrayList<>();

        if ((isChannel && !PinnedReactionsConfig.USE_PINNED_REACTIONS_CHANNELS.get())
                || (!isChannel && !PinnedReactionsConfig.USE_PINNED_REACTIONS_CHATS.get())) {
            return reactions;
        }

        try {
            String value = isChannel
                    ? PinnedReactionsConfig.PINNED_REACTIONS_CHANNELS.get()
                    : PinnedReactionsConfig.PINNED_REACTIONS_CHATS.get();
            JSONArray list = new JSONArray(new JSONTokener(value));

            int successHandled = 0;
            for (int i = 0; i < list.length(); i++) {
                try {
                    ReactionsLayoutInBubble.VisibleReaction visibleReaction = new ReactionsLayoutInBubble.VisibleReaction();
                    JSONObject object = list.getJSONObject(i);
                    if (object.has("emoticon")) {
                        visibleReaction.emojicon = object.getString("emoticon");
                        visibleReaction.hash = visibleReaction.emojicon.hashCode();
                        successHandled++;
                    } else if (object.has("document_id")) {
                        visibleReaction.documentId = object.getLong("document_id");
                        visibleReaction.hash = visibleReaction.documentId;
                        successHandled++;
                    }
                    reactions.add(visibleReaction);
                } catch (JSONException ignored) {
                }

                if (successHandled >= PinnedReactionsConfig.PINNED_REACTIONS_LIMIT) {
                    break;
                }
            }
        } catch (JSONException ignored) {
        }

        return reactions;
    }

    public static int getFavoriteReactionsCount() {
        return getFavoriteReactions(true).size() + getFavoriteReactions(false).size();
    }
}
