package io.github.chiyomeow.chiyogram.ui.components;

import android.annotation.SuppressLint;
import android.content.Context;
import android.view.View;

import org.telegram.messenger.MessageObject;

/**
 * 1px placeholder view representing a filtered/hidden message inside chat recycler lists
 * (migrated from legacy {@code com.radolyn.ayugram.ui.DummyView}).
 */
@SuppressLint("ViewConstructor")
public class DummyView extends View {
    private MessageObject messageObject;

    public DummyView(Context context) {
        super(context);
        setMinimumHeight(1);
    }

    public MessageObject getMessageObject() {
        return messageObject;
    }

    public void setMessageObject(MessageObject messageObject) {
        this.messageObject = messageObject;
    }
}
