package dock;

import com.sun.jna.platform.win32.WinDef.*;
import com.sun.jna.platform.win32.WinUser.GUITHREADINFO;
import com.sun.jna.platform.win32.WinUser.MONITORINFO;
import static dock.Desktop.*;

// Native child windows receive their mouse input outside Swing. Track the window being
// moved, not text-selection gestures or changes to the position of the IDE.
final class DragOut {
    private static final int WM_CANCELMODE=0x1f, WM_SYSCOMMAND=0x112, SC_MOVE=0xf010, HTCAPTION=2;
    private static final int SWP_SHOWWINDOW=0x40, GUI_INMOVESIZE=2;
    private final int button=u.GetSystemMetrics(23)==0 ? 1 : 2; // SM_SWAPBUTTON
    private boolean tracking;
    private int startX,startY,gripX,gripY;
    private final POINT point=new POINT();

    void reset(){tracking=false;}

    private static RECT workArea(POINT cursor) {
        var monitor=u.MonitorFromPoint(new POINT.ByValue(cursor.x,cursor.y),2);
        MONITORINFO info=new MONITORINFO();
        info.cbSize=info.size();
        return monitor!=null && u.GetMonitorInfo(monitor,info).booleanValue()?info.rcWork:null;
    }

    static RECT dragBounds(RECT normal,RECT work,POINT cursor,int dockWidth,int gripX,int gripY) {
        // WINDOWPLACEMENT uses workspace coordinates. Only its dimensions matter
        // here: the pointer determines the new position in screen coordinates.
        int width=normal.right-normal.left, height=normal.bottom-normal.top;
        check(width>0 && height>0 && dockWidth>0,"无法读取豆包原窗口尺寸");
        if(work!=null) {
            width=Math.min(width,work.right-work.left);
            height=Math.min(height,work.bottom-work.top);
        }
        // Keep the same relative point along the title bar, but do not scale
        // the vertical offset with the height of the document.
        int offset=(int)Math.round((double)gripX*width/dockWidth);
        int x=cursor.x-Math.max(0,Math.min(width-1,offset));
        int y=cursor.y-Math.max(0,Math.min(height-1,gripY));
        if(work!=null) {
            x=Math.max(work.left,Math.min(work.right-width,x));
            y=Math.max(work.top,Math.min(work.bottom-height,y));
        }
        RECT result=new RECT();
        result.left=x;result.top=y;result.right=x+width;result.bottom=y+height;
        return result;
    }

    boolean poll(Desktop session) {
        boolean held=u.GetAsyncKeyState(button)<0;
        if(!held && !tracking) return false;
        if(!session.embedded() || !u.GetCursorPos(point)) {reset();return false;}
        RECT host=bounds(session.host), child=bounds(session.h);
        int dx=child.left-host.left, dy=child.top-host.top;
        int dpi=Math.max(96,api.GetDpiForWindow(session.h));
        int threshold=6*dpi/96;
        boolean shifted=Math.max(Math.abs(dx),Math.abs(dy))>=threshold;
        if(!tracking){
            gripX=point.x-child.left;
            gripY=point.y-child.top;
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
        if(host.right<=host.left || host.bottom<=host.top) return false;
        // A minimized or maximized window's live rectangle is not its restore size.
        RECT normal=(session.style&(MIN|MAX))==0 ? session.before : session.placement.rcNormalPosition;
        RECT target=dragBounds(normal,workArea(point),point,host.right-host.left,gripX,gripY);
        if(held){
            // End the child move loop and its cursor clipping before reparenting.
            u.SendMessageTimeout(session.h,WM_CANCELMODE,new WPARAM(0),new LPARAM(0),2,100,new DWORDByReference());
        }
        session.detachFrame();
        check(u.SetWindowPos(session.h,null,target.left,target.top,target.right-target.left,target.bottom-target.top,
            FRAME_CHANGED|SWP_SHOWWINDOW),"脱离窗口失败");
        session.changed=false;
        u.SetForegroundWindow(session.h);
        // Restoring the native frame can take several mouse moves. Re-anchor
        // once before Windows resumes the drag, using the original press point.
        int positionedX=point.x, positionedY=point.y;
        if(held && u.GetCursorPos(point) && (point.x!=positionedX || point.y!=positionedY)){
            RECT current=dragBounds(normal,workArea(point),point,host.right-host.left,gripX,gripY);
            if(current.left!=target.left || current.top!=target.top)
                u.SetWindowPos(session.h,null,current.left,current.top,0,0,KEEP_Z|1);
        }
        if(held && u.GetAsyncKeyState(button)<0){
            // The drag threshold has already been crossed. Another button-down
            // would make Chromium consume the first mouse move a second time.
            long coords=((long)(point.y&0xffff)<<16)|(point.x&0xffff);
            u.PostMessage(session.h,WM_SYSCOMMAND,new WPARAM(SC_MOVE|HTCAPTION),new LPARAM(coords));
        }
        reset();
        return true;
    }
}
