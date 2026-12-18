package dock;

import com.sun.jna.platform.win32.WinDef.*;
import com.sun.jna.platform.win32.WinUser.GUITHREADINFO;
import static dock.Desktop.*;

// Native child windows receive their mouse input outside Swing. Track the window being
// moved, not text-selection gestures or changes to the position of the IDE.
final class DragOut {
    private static final int WM_CANCELMODE=0x1f, WM_NCLBUTTONDOWN=0xa1, HTCAPTION=2;
    private static final int SWP_SHOWWINDOW=0x40, GUI_INMOVESIZE=2;
    private final int button=u.GetSystemMetrics(23)==0 ? 1 : 2; // SM_SWAPBUTTON
    private boolean tracking;
    private int startX,startY;
    private final POINT point=new POINT();

    void reset(){tracking=false;}

    boolean poll(Desktop session) {
        boolean held=u.GetAsyncKeyState(button)<0;
        if(!held && !tracking) return false;
        if(!session.embedded() || !u.GetCursorPos(point)) {reset();return false;}
        RECT host=bounds(session.host), child=bounds(session.h);
        int dx=child.left-host.left, dy=child.top-host.top;
        int dpi=Math.max(96,api.GetDpiForWindow(session.h));
        int threshold=6*dpi/96;
        boolean shifted=Math.max(Math.abs(dx),Math.abs(dy))>=threshold;
        int gripX=point.x-child.left, gripY=point.y-child.top;
        if(!tracking){
            if(gripX<0 || gripX>=child.right-child.left || gripY<0 || gripY>48*dpi/96) return false;
            startX=point.x;
            startY=point.y;
            tracking=true;
        }
        // Some Windows configurations move only an outline during a drag.
        boolean moving=false;
        if(held && !shifted && Math.max(Math.abs(point.x-startX),Math.abs(point.y-startY))>=threshold){
            GUITHREADINFO info=new GUITHREADINFO();
            info.cbSize=info.size();
            int tid=u.GetWindowThreadProcessId(session.h,null);
            moving=tid!=0 && u.GetGUIThreadInfo(tid,info) && (info.flags&GUI_INMOVESIZE)!=0
                && session.h.equals(info.hwndMoveSize);
        }
        if(!held) reset();
        if(!moving && !shifted){
            if(!held && (dx!=0 || dy!=0)) session.resize(true);
            return false;
        }
        if(api.IsHungAppWindow(session.h)) return false;
        if(moving){gripX=startX-host.left;gripY=startY-host.top;}
        int width=host.right-host.left, height=host.bottom-host.top;
        if(width<=0 || height<=0) return false;
        if(held){
            // End the child move loop and its cursor clipping before reparenting.
            u.SendMessageTimeout(session.h,WM_CANCELMODE,new WPARAM(0),new LPARAM(0),2,100,new DWORDByReference());
        }
        session.detachFrame();
        check(u.SetWindowPos(session.h,null,point.x-gripX,point.y-gripY,width,height,
            FRAME_CHANGED|SWP_SHOWWINDOW),"脱离窗口失败");
        session.changed=false;
        u.SetForegroundWindow(session.h);
        if(held && u.GetAsyncKeyState(button)<0){
            // Resume the same press as a normal desktop title-bar drag.
            long coords=((long)(point.y&0xffff)<<16)|(point.x&0xffff);
            u.PostMessage(session.h,WM_NCLBUTTONDOWN,new WPARAM(HTCAPTION),new LPARAM(coords));
        }
        reset();
        return true;
    }
}
