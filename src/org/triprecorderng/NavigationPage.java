package org.triprecorderng;

import android.content.Context;
import android.widget.FrameLayout;

/** A tab keeps its widgets and refresh callback across visits. */
final class NavigationPage extends FrameLayout {
    Runnable refresh;
    TweaksPage.Host.BackHandler back;
    boolean dirty = true;
    NavigationPage(Context context) { super(context); }
}
