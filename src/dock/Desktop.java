package dock;

import com.sun.jna.*;
import com.sun.jna.platform.win32.User32;
import com.sun.jna.platform.win32.WinDef.*;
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
    }
    static final Extra api = Native.load("user32", Extra.class);
    static final int STYLE=-16, EXSTYLE=-20, CHILD=0x40000000, VISIBLE=0x10000000,
        MIN=0x20000000, MAX=0x01000000, FRAME=0x00cf0000, POPUP=0x80000000;
    static final int KEEP_Z=4|16|512, FRAME_CHANGED=32;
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
        placement.length=placement.size();
        check(u.GetWindowPlacement(h,placement).booleanValue(),"无法保存窗口位置");
    }
    boolean alive() {return u.IsWindow(h) && pid(h)==process && type(h).equals("Chrome_WidgetWin_1");}
    boolean embedded() {return host!=null && alive() && host.equals(u.GetParent(h));}
    void attach(Canvas canvas) {
        host=new HWND(Native.getComponentPointer(canvas));
        check(api.AreDpiAwarenessContextsEqual(api.GetWindowDpiAwarenessContext(h),
                api.GetWindowDpiAwarenessContext(host)),"窗口 DPI 模式不兼容");
        check(alive() && u.GetParent(h)==null,"豆包窗口已变化");
        width=height=0;
        changed=true;
        if((u.GetWindowLong(h,STYLE)&(MIN|MAX|VISIBLE))!=VISIBLE) u.ShowWindow(h,1);
        int child=(style&~(MIN|MAX|POPUP|FRAME))|CHILD|VISIBLE;
        u.SetWindowLong(h,STYLE,child);
        check((u.GetWindowLong(h,STYLE)&CHILD)!=0,"窗口样式修改失败，请检查权限");
        u.SetParent(h,host);
        check(embedded(),"Windows 未允许嵌入");
        resize(true);
    }
    int width,height;
    void resize(boolean frame) {
        RECT r=new RECT();
        if(!u.GetClientRect(host,r) || r.right<1 || r.bottom<1) return;
        if(!frame && width==r.right && height==r.bottom) return;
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
    void restore() {
        if(!changed || !alive()) return;
        detachFrame();
        u.SetWindowPos(h,null,0,0,0,0,KEEP_Z|3|FRAME_CHANGED);
        check(u.SetWindowPlacement(h,placement).booleanValue(),"恢复窗口位置失败");
        if((style&VISIBLE)==0) u.ShowWindow(h,0);
        changed=false;
    }
}
