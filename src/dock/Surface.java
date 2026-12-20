package dock;

import com.sun.jna.platform.win32.WinDef.HWND;
import com.sun.jna.platform.win32.WinDef.RECT;
import static dock.Desktop.*;

// Chromium can keep dispatching native messages while the web content is hidden
// or the compositor is still drawing an old full-screen surface.
final class Surface {
    static HWND input(HWND h) {
        return u.FindWindowEx(h,null,"Chrome_RenderWidgetHostHWND",null);
    }
    static boolean stale(HWND h) {
        HWND input=input(h);
        HWND surface=u.FindWindowEx(h,null,"Intermediate D3D Window",null);
        // Chromium can hide its accessibility/input HWND and dispatch mouse events
        // through the top-level widget while the D3D surface is still healthy.
        if(input==null || (u.IsWindowVisible(input) && u.IsWindowEnabled(input))) return false;
        if(surface==null || !u.IsWindowVisible(surface)) return true;
        // A surface can grow in 512-pixel increments and stay at its peak size
        // after restore. A desktop browser with a live surface can also hide its
        // input HWND until reparented. Assess the size only in the visible dock.
        if((u.GetWindowLong(h,STYLE)&CHILD)==0 || !u.IsWindowVisible(h)) return false;
        RECT client=new RECT(), layer=new RECT();
        if(!u.GetClientRect(h,client) || !u.GetClientRect(surface,layer)) return false;
        return oversized(client.right,client.bottom,layer.right,layer.bottom);
    }
    static boolean oversized(int w,int h,int sw,int sh) {
        return w>0 && h>0 && (sw>w+Math.max(512,w/5) || sh>h+Math.max(512,h/5));
    }
    static boolean frameIconified(HWND host) {
        HWND frame=u.GetAncestor(host,2);
        return frame!=null && (u.GetWindowLong(frame,STYLE)&MIN)!=0;
    }
    static HWND chatPopup(int process) {
        HWND[] result={null};
        u.EnumWindows((h,p)->{
            if(pid(h)!=process || u.GetParent(h)!=null || !u.IsWindowVisible(h)
                || !type(h).equals("Chrome_WidgetWin_1") || (u.GetWindowLong(h,EXSTYLE)&0x80)==0
                || (u.GetWindowLong(h,STYLE)&POPUP)==0) return true;
            HWND view=input(h);
            RECT size=new RECT();
            if(view!=null && u.GetClientRect(view,size) && size.right>=340 && size.bottom>=320
                && u.IsWindowVisible(view) && u.IsWindowEnabled(view) && !api.IsHungAppWindow(h)) {
                result[0]=h;
                return false;
            }
            return true;
        },null);
        return result[0];
    }
}
