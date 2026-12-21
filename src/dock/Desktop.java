package dock;

import com.sun.jna.*;
import com.sun.jna.platform.win32.User32;
import com.sun.jna.platform.win32.WinDef.*;
import com.sun.jna.platform.win32.WinUser.HMONITOR;
import com.sun.jna.platform.win32.WinUser.MONITORINFO;
import com.sun.jna.platform.win32.WinUser.WINDOWPLACEMENT;
import com.sun.jna.ptr.IntByReference;
import com.sun.jna.win32.StdCallLibrary;
import java.awt.Canvas;
import java.nio.file.*;
import java.util.*;

final class Desktop {
    static final User32 u = User32.INSTANCE;
    interface Extra extends StdCallLibrary {
        boolean IsHungAppWindow(HWND h);
        Pointer GetWindowDpiAwarenessContext(HWND h);
        boolean AreDpiAwarenessContextsEqual(Pointer a, Pointer b);
        int GetDpiForWindow(HWND h);
        HWND WindowFromPoint(long point);
    }
    static final Extra api = Native.load("user32", Extra.class);
    static final int STYLE=-16, EXSTYLE=-20, CHILD=0x40000000, VISIBLE=0x10000000,
        MIN=0x20000000, MAX=0x01000000, FRAME=0x00cf0000, POPUP=0x80000000;
    static final int KEEP_Z=4|16|512, FRAME_CHANGED=32;
    private static final int SW_SHOWMAXIMIZED=3, SW_SHOWNOACTIVATE=4, SW_SHOWMINNOACTIVE=7;
    private static final int MONITOR_DEFAULTTONEAREST=2;
    enum Exit { RESTORE, OPEN, MAXIMIZE, MINIMIZE }
    static int pid(HWND h) {
        IntByReference id=new IntByReference();
        u.GetWindowThreadProcessId(h,id);
        return id.getValue();
    }
    static String type(HWND h) {
        char[] name=new char[128];
        u.GetClassName(h,name,name.length);
        return Native.toString(name);
    }
    static HWND find() {
        Set<Integer> ids=new HashSet<>();
        try (var all=ProcessHandle.allProcesses()) {
            all.filter(p->p.info().command().orElse("").toLowerCase(Locale.ROOT).endsWith("\\doubao.exe"))
               .forEach(p->ids.add((int)p.pid()));
        }
        List<HWND> list=new ArrayList<>();
        u.EnumWindows((h,p)->{
            if(ids.contains(pid(h)) && u.GetParent(h)==null && type(h).equals("Chrome_WidgetWin_1")
              && (u.GetWindowLong(h,EXSTYLE)&0x80)==0 && (u.GetWindowLong(h,STYLE)&FRAME)==FRAME
              && u.GetWindowTextLength(h)>0) list.add(h);
            return true;
        },null);
        return list.stream().max(Comparator.comparingInt(h->{
            char[] title=new char[16];
            u.GetWindowText(h,title,title.length);
            return (u.IsWindowVisible(h)?8:0)+(Native.toString(title).equals("豆包")?4:0);
        })).orElse(null);
    }
    static void launch() throws java.io.IOException {
        Path launcher=Path.of(System.getenv("LOCALAPPDATA"),"Doubao","Application","Doubao.exe");
        if(!Files.isRegularFile(launcher)) throw new java.io.IOException("请先打开豆包桌面端");
        new ProcessBuilder(launcher.toString()).start();
    }
    static RECT bounds(HWND w) {
        RECT r=new RECT();
        check(u.GetWindowRect(w,r),"无法读取窗口位置");
        return r;
    }
    static void check(boolean ok,String message) {
        if(!ok) throw new IllegalStateException(message);
    }
    final HWND h;
    final int process, style, ex;
    final WINDOWPLACEMENT placement=new WINDOWPLACEMENT();
    final RECT before;
    final HMONITOR originalMonitor;
    HWND host;
    boolean changed;
    Desktop(HWND window) {
        h=window;
        process=pid(h);
        check(process!=0 && u.GetParent(h)==null && !api.IsHungAppWindow(h)
            && u.IsWindowEnabled(h),"请先关闭豆包弹窗并确认客户端可响应");
        style=u.GetWindowLong(h,STYLE);
        ex=u.GetWindowLong(h,EXSTYLE);
        before=bounds(h);
        originalMonitor=u.MonitorFromWindow(h,MONITOR_DEFAULTTONEAREST);
        placement.length=placement.size();
        check(u.GetWindowPlacement(h,placement).booleanValue(),"无法保存窗口位置");
    }
    boolean alive() {return u.IsWindow(h) && pid(h)==process && type(h).equals("Chrome_WidgetWin_1");}
    // Chromium needs its own top-level activation for TSF and its compositor.
    // The canvas is a geometry reference only. Never join input queues.
    private RECT lastBox;
    private HWND lastForeground;
    boolean docked() {
        return changed && host!=null && u.IsWindow(host) && alive() && u.GetParent(h)==null;
    }
    void prepare(Canvas canvas) {
        host=new HWND(Native.getComponentPointer(canvas));
        check(api.AreDpiAwarenessContextsEqual(api.GetWindowDpiAwarenessContext(h),
                api.GetWindowDpiAwarenessContext(host)),"窗口 DPI 模式不兼容");
        check(alive() && u.GetParent(h)==null,"豆包窗口已变化");
        lastBox=null;
        lastForeground=null;
        int flags=u.GetWindowLong(h,STYLE);
        check((flags&VISIBLE)!=0,"豆包已隐藏，请重新连接");
        changed=true;
        if((flags&(MIN|MAX))!=0) {
            u.ShowWindow(h,SW_SHOWNOACTIVATE);
            if((u.GetWindowLong(h,STYLE)&MAX)!=0) u.ShowWindow(h,9);
        }
    }
    void follow() {
        if(!docked() || !u.IsWindowVisible(host) || api.IsHungAppWindow(h)) return;
        if((u.GetWindowLong(h,STYLE)&(VISIBLE|MIN|MAX))!=VISIBLE) return;
        HWND frame=u.GetAncestor(host,2), active=u.GetForegroundWindow();
        if(frame==null || Surface.frameIconified(host)) return;
        boolean raise=frame.equals(active) && !frame.equals(lastForeground);
        lastForeground=active;
        RECT box=bounds(host);
        int w=box.right-box.left, height=box.bottom-box.top;
        if(w<1 || height<1) return;
        boolean moved=lastBox==null || lastBox.left!=box.left || lastBox.top!=box.top
            || lastBox.right!=box.right || lastBox.bottom!=box.bottom;
        if(!raise && frame.equals(active)){
            long center=((long)((box.top+box.bottom)/2)<<32)|(((box.left+box.right)/2)&0xffffffffL);
            HWND hit=api.WindowFromPoint(center);
            raise=host.equals(hit) || frame.equals(hit);
        }
        if(!moved && !raise) return;
        // Raise once when the editor becomes active, never set global TOPMOST.
        int flags=0x10|0x200; // NOACTIVATE | NOOWNERZORDER
        if(!raise) flags|=4;
        if(!moved) flags|=3;
        check(u.SetWindowPos(h,raise?frame:null,box.left,box.top,w,height,flags),"侧栏定位失败");
        // First put the client immediately behind the active IDE, then move
        // just the IDE behind the client. Neither window becomes topmost.
        if(raise && frame.equals(u.GetForegroundWindow())){
            u.SetWindowPos(frame,h,0,0,0,0,0x213);
        }
        lastBox=box;
    }
    private WINDOWPLACEMENT desktopPlacement(Exit exit) {
        if(exit!=Exit.MAXIMIZE && exit!=Exit.MINIMIZE) return placement;
        WINDOWPLACEMENT next=new WINDOWPLACEMENT();
        next.length=next.size();
        next.showCmd=exit==Exit.MAXIMIZE ? SW_SHOWMAXIMIZED : SW_SHOWMINNOACTIVE;
        if(exit==Exit.MINIMIZE && ((style&MAX)!=0 ||
            (placement.flags&WINDOWPLACEMENT.WPF_RESTORETOMAXIMIZED)!=0))
            next.flags=WINDOWPLACEMENT.WPF_RESTORETOMAXIMIZED;
        next.ptMaxPosition.x=next.ptMaxPosition.y=-1;
        next.ptMinPosition.x=next.ptMinPosition.y=-1;
        next.rcNormalPosition=placement.rcNormalPosition;
        // Maximize on the monitor displaying the IDE, even when the original
        // desktop window was on a different monitor. Preserve its restore size.
        if(exit==Exit.MAXIMIZE && host!=null) {
            HMONITOR current=u.MonitorFromWindow(host,MONITOR_DEFAULTTONEAREST);
            if(current!=null && !current.equals(originalMonitor)) {
                MONITORINFO info=new MONITORINFO();
                info.cbSize=info.size();
                if(u.GetMonitorInfo(current,info).booleanValue())
                    next.rcNormalPosition=centeredPlacement(placement.rcNormalPosition,info);
            }
        }
        return next;
    }
    static RECT centeredPlacement(RECT normal, MONITORINFO info) {
        // WINDOWPLACEMENT of a non-tool window uses workspace coordinates.
        int width=info.rcWork.right-info.rcWork.left, height=info.rcWork.bottom-info.rcWork.top;
        int w=Math.min(width,normal.right-normal.left), h=Math.min(height,normal.bottom-normal.top);
        RECT r=new RECT();
        r.left=info.rcMonitor.left+(width-w)/2;
        r.top=info.rcMonitor.top+(height-h)/2;
        r.right=r.left+w;
        r.bottom=r.top+h;
        return r;
    }
    // A taskbar close is a Chromium hide, not a Windows minimize. Calling
    // SetWindowPlacement(SW_SHOWMINNOACTIVE) here re-shows the native HWND
    // while Chromium still considers its compositor hidden.
    private void restoreHiddenBounds() {
        if(!changed || (u.GetWindowLong(h,STYLE)&(MIN|MAX))!=0) return;
        RECT r=before;
        int dx=0,dy=0;
        if((style&(MIN|MAX))!=0) {
            r=placement.rcNormalPosition;
            // WINDOWPLACEMENT uses workspace coordinates for main windows.
            MONITORINFO info=new MONITORINFO();
            info.cbSize=info.size();
            if(originalMonitor==null || !u.GetMonitorInfo(originalMonitor,info).booleanValue()) return;
            dx=info.rcWork.left-info.rcMonitor.left;
            dy=info.rcWork.top-info.rcMonitor.top;
        }
        // Do not show, activate or change the z-order of a tray window.
        if(r.right>r.left && r.bottom>r.top && !api.IsHungAppWindow(h))
            u.SetWindowPos(h,null,r.left+dx,r.top+dy,r.right-r.left,r.bottom-r.top,KEEP_Z);
    }
    void restore() { release(Exit.RESTORE); }
    void release(Exit exit) {
        if(!alive() || (!changed && exit!=Exit.MINIMIZE)) return;
        if(u.GetParent(h)!=null) return;
        if(!u.IsWindowVisible(h)) {
            restoreHiddenBounds();
            changed=false;
            return;
        }
        WINDOWPLACEMENT next=desktopPlacement(exit);
        check(u.SetWindowPlacement(h,next).booleanValue(),"恢复窗口位置失败");
        if(exit==Exit.RESTORE && (style&VISIBLE)==0) u.ShowWindow(h,0);
        if(exit==Exit.OPEN && (style&(MIN|VISIBLE))!=VISIBLE) u.ShowWindow(h,9);
        if(exit==Exit.MAXIMIZE || exit==Exit.OPEN) u.SetForegroundWindow(h);
        changed=false;
    }
}
