package com.termux.app;

import android.animation.ValueAnimator;
import android.os.Build;
import android.view.View;
import android.view.animation.DecelerateInterpolator;

final class FluxUiMotion {
    private FluxUiMotion(){}
    static void enter(View view){
        if(view==null)return;
        view.animate().cancel();
        view.setAlpha(1f);
        if(Build.VERSION.SDK_INT>=26&&!ValueAnimator.areAnimatorsEnabled())return;
        view.post(()->{
            if(!view.isShown())return;
            view.setAlpha(0.75f);
            view.animate().alpha(1f).setDuration(160)
                .setInterpolator(new DecelerateInterpolator()).start();
        });
    }
}
