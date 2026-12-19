package com.termux.app;
import org.junit.Test;
import java.util.EnumSet;
import static org.junit.Assert.*;
public class FluxAlpha40RegressionTest {
    @Test public void paletteContrast(){
        for(boolean dark:new boolean[]{true,false}){
            FluxDesignTokens.Palette p=FluxDesignTokens.palette(dark);
            assertTrue(FluxDesignTokens.contrast(p.text,p.background)>=4.5);
            assertTrue(FluxDesignTokens.contrast(p.text,p.surface)>=4.5);
            assertTrue(FluxDesignTokens.contrast(p.muted,p.surface)>=4.5);
            assertTrue(FluxDesignTokens.contrast(p.primary,p.onPrimary)>=4.5);
            assertTrue(FluxDesignTokens.contrast(p.error,p.surface)>=4.5);
            assertTrue(FluxDesignTokens.contrast(p.warning,p.surface)>=4.5);
        }
    }
    @Test public void minimumTouchTarget(){assertTrue(FluxDesignTokens.TOUCH_MIN>=48);}
    @Test public void workspaceCoverage(){
        EnumSet<FluxWorkspacePresets.Action> seen=EnumSet.noneOf(FluxWorkspacePresets.Action.class);
        for(FluxWorkspacePresets.Preset p:FluxWorkspacePresets.Preset.values()){
            assertEquals(p,FluxWorkspacePresets.restore(p.name()));assertEquals(3,p.actions().length);
            for(FluxWorkspacePresets.Action a:p.actions())assertTrue(seen.add(a));
        }
        assertEquals(12,seen.size());
    }
    @Test public void workspaceFallback(){assertEquals(FluxWorkspacePresets.Preset.LOCAL,FluxWorkspacePresets.restore(null));assertEquals(FluxWorkspacePresets.Preset.LOCAL,FluxWorkspacePresets.restore("unknown"));}
    @Test public void workspaceImmutability(){FluxWorkspacePresets.Preset p=FluxWorkspacePresets.Preset.SERVER;FluxWorkspacePresets.Action first=p.actions()[0];p.actions()[0]=null;assertEquals(first,p.actions()[0]);}
}
