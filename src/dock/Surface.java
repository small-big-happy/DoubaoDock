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
        if(input==null) return false;
        boolean interactive=u.IsWindowVisible(input) && u.IsWindowEnabled(input);
        if(surface==null || !u.IsWindowVisible(surface)) return !interactive;
        // A native top-level window can respond normally even though Chromium
        // has stopped updating its D3D layer. Check both window styles. A
        // minimized window has no usable live bounds until it is restored.
        if((u.GetWindowLong(h,STYLE)&(VISIBLE|MIN))!=VISIBLE) return false;
        RECT view=new RECT(),layer=new RECT();
        if(!u.GetWindowRect(input,view) || !u.GetWindowRect(surface,layer)) return false;
        int w=view.right-view.left, height=view.bottom-view.top;
        int sw=layer.right-layer.left, sh=layer.bottom-layer.top;
        if(interactive) return undersized(w,height,sw,sh);
        // Buffers can temporarily grow in 512-pixel steps. A large layer
        // alone is not evidence of a stall if the input window is live.
        return oversized(w,height,sw,sh);
    }
    static boolean oversized(int w,int h,int sw,int sh) {
        return w>0 && h>0 && (sw>w+Math.max(512,w/5) || sh>h+Math.max(512,h/5));
    }
    static boolean undersized(int w,int h,int sw,int sh) {
        return w>0 && h>0 && (sw<w-64 || sh<h-64);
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
