package dock;

import com.sun.jna.platform.win32.WinDef.*;
import static dock.Desktop.*;

// Keep the healthy chat popup independent. Do not reparent a second Chromium
// window after the main view has lost its rendering surface.
final class ChatPopup {
    private final HWND h,host,view;
    private final int process;
    private final RECT original;
    private int targetX=Integer.MIN_VALUE,targetY;
    private final boolean wasTopmost;
    private boolean raised;
    private static final HWND NOT_TOPMOST=new HWND(com.sun.jna.Pointer.createConstant(-2));
    private static final HWND TOPMOST=new HWND(com.sun.jna.Pointer.createConstant(-1));
    private static final int TRANSPARENT=0x20, LAYERED=0x80000;
    ChatPopup(HWND h, HWND host) {
        this.h=h;
        this.host=host;
        process=pid(h);
        view=Surface.input(h);
        original=bounds(h);
        wasTopmost=(u.GetWindowLong(h,EXSTYLE)&8)!=0;
    }
    boolean alive(){
        return view!=null && u.IsWindow(h) && pid(h)==process && u.GetParent(h)==null
            && h.equals(u.GetParent(view)) && u.IsWindowVisible(h);
    }
    boolean follow() {
        if(!alive()) return false;
        if(api.IsHungAppWindow(h)) return true;
        HWND frame=u.GetAncestor(host,2);
        HWND foreground=u.GetForegroundWindow();
        boolean active=frame!=null && (h.equals(foreground) || frame.equals(foreground));
        if(!active || Surface.frameIconified(host) || !u.IsWindowVisible(host)){
            if(raised && wasTopmost) u.SetWindowPos(h,NOT_TOPMOST,0,0,0,0,0x13);
            raised=false;
            return true;
        }
        if(!raised){
            u.SetWindowPos(h,wasTopmost?TOPMOST:null,0,0,0,0,0x13);
            raised=true;
        }
        RECT box=bounds(host), outer=bounds(h), inner=bounds(view);
        if(targetX!=Integer.MIN_VALUE && (Math.abs(outer.left-targetX)>15 || Math.abs(outer.top-targetY)>15))
            return false; // user pulled the popup away
        int x=box.left+Math.max(0,(box.right-box.left-inner.right+inner.left)/2)-(inner.left-outer.left);
        int y=box.top-(inner.top-outer.top);
        if(targetX!=x || targetY!=y) {
            check(u.SetWindowPos(h,null,x,y,0,0,KEEP_Z|1),"对话浮窗定位失败");
            RECT actual=bounds(h);
            targetX=actual.left;targetY=actual.top;
        }
        // The floating chat can enable click-through when it loses activation.
        // Clear it only while using this chat or the associated IDE frame.
        int ex=u.GetWindowLong(h,EXSTYLE);
        if((ex&(TRANSPARENT|LAYERED))==(TRANSPARENT|LAYERED)){
            u.SetWindowLong(h,EXSTYLE,ex&~(TRANSPARENT|LAYERED));
            u.SetWindowPos(h,null,0,0,0,0,KEEP_Z|3|FRAME_CHANGED);
        }
        return true;
    }
    void release(Exit exit) {
        if(!alive()) return;
        if(wasTopmost && !raised) u.SetWindowPos(h,TOPMOST,0,0,0,0,0x13);
        if(exit!=Exit.OPEN) u.SetWindowPos(h,null,original.left,original.top,0,0,KEEP_Z|1);
        if(exit==Exit.MINIMIZE) u.ShowWindow(h,7);
    }
}
