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
        HWND GetFocus();
        boolean IsChild(HWND parent, HWND child);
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
            return (u.IsWindowVisible(h)?2:0)+(Native.toString(title).equals("豆包")?4:0);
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
    boolean embedded() {return host!=null && alive() && host.equals(u.GetParent(h));}
    void prepare(Canvas canvas) {
        host=new HWND(Native.getComponentPointer(canvas));
        check(api.AreDpiAwarenessContextsEqual(api.GetWindowDpiAwarenessContext(h),
                api.GetWindowDpiAwarenessContext(host)),"窗口 DPI 模式不兼容");
        check(alive() && u.GetParent(h)==null,"豆包窗口已变化");
        width=height=0;
        if((u.GetWindowLong(h,STYLE)&(MIN|MAX|VISIBLE))!=VISIBLE) {
            changed=true;
            // Activating the restored desktop window can leave it registered as
            // the foreground window after SetParent. The first click then
            // reactivates AWT instead of focusing the chat.
            u.ShowWindow(h,SW_SHOWNOACTIVATE);
            if((u.GetWindowLong(h,STYLE)&MAX)!=0) u.ShowWindow(h,9);
        }
    }
    void attach(Canvas canvas) {
        if(host==null) prepare(canvas);
        check(alive() && u.GetParent(h)==null && !api.IsHungAppWindow(h),"豆包窗口不可用");
        changed=true;
        int child=(style&~(MIN|MAX|POPUP|FRAME))|CHILD|VISIBLE;
        u.SetWindowLong(h,STYLE,child);
        check((u.GetWindowLong(h,STYLE)&CHILD)!=0,"窗口样式修改失败，请检查权限");
        u.SetParent(h,host);
        check(embedded(),"Windows 未允许嵌入");
        resize(true);
        // Some clients activate themselves while restoring. Normalize only our
        // own embedded foreground HWND; never steal activation from another app.
        if(h.equals(u.GetForegroundWindow())) {
            HWND frame=u.GetAncestor(host,2);
            if(frame!=null) u.SetForegroundWindow(frame);
        }
    }
    int width,height;
    void resize(boolean frame) {
        RECT r=new RECT();
        if(!u.GetClientRect(host,r) || r.right<1 || r.bottom<1) return;
        if(!frame && width==r.right && height==r.bottom) {
            RECT actual=new RECT();
            if(!u.GetWindowRect(h,actual) || (actual.right-actual.left==width && actual.bottom-actual.top==height)) return;
        }
        check(u.SetWindowPos(h,null,0,0,r.right,r.bottom,KEEP_Z|(frame?FRAME_CHANGED:0x4000)),"调整窗口失败");
        width=r.right;
        height=r.bottom;
    }
    void detachFrame() {
        if(embedded()) u.SetParent(h,null);
        check(u.GetParent(h)==null || u.GetDesktopWindow().equals(u.GetParent(h)),"解除嵌入失败");
        u.SetWindowLong(h,STYLE,style&~(MIN|MAX));
        u.SetWindowLong(h,EXSTYLE,ex);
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
    void restore() { release(Exit.RESTORE); }
    void release(Exit exit) {
        if(!alive() || (!changed && exit!=Exit.MINIMIZE)) return;
        WINDOWPLACEMENT next=desktopPlacement(exit);
        detachFrame();
        u.SetWindowPos(h,null,0,0,0,0,KEEP_Z|3|FRAME_CHANGED);
        check(u.SetWindowPlacement(h,next).booleanValue(),"恢复窗口位置失败");
        if(exit==Exit.RESTORE && (style&VISIBLE)==0) u.ShowWindow(h,0);
        if(exit==Exit.OPEN && (style&(MIN|VISIBLE))!=VISIBLE) u.ShowWindow(h,9);
        if(exit==Exit.MAXIMIZE || exit==Exit.OPEN) u.SetForegroundWindow(h);
        changed=false;
    }
}
