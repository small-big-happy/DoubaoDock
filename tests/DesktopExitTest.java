package dock;

import com.sun.jna.Native;
import com.sun.jna.platform.win32.WinDef.*;
import com.sun.jna.platform.win32.WinUser.MONITORINFO;
import com.sun.jna.win32.StdCallLibrary;
import java.awt.Frame;
import java.awt.Robot;
import java.awt.event.InputEvent;
import java.util.Arrays;
import java.util.function.BooleanSupplier;
import javax.swing.JFrame;
import javax.swing.SwingUtilities;
import static dock.Desktop.*;

/** Exercises the native desktop handoff in a disposable IDE-shaped frame. */
public final class DesktopExitTest {
    private static JFrame frame;
    private static DockPanel panel;
    private static HWND h;
    private static boolean live;
    private static javax.swing.Timer trace;
    private static String previous="";
    private static void logState(){
        if(!u.IsWindow(h)) return;
        HWND surface=u.FindWindowEx(h,null,"Intermediate D3D Window",null);
        HWND input=Surface.input(h);
        String state="style="+Integer.toHexString(u.GetWindowLong(h,STYLE))+" parent="+u.GetParent(h)
            +" active="+u.GetForegroundWindow()+" rect="+bounds(h)+" input="+(input!=null && u.IsWindowVisible(input))
            +" layer="+(surface!=null?bounds(surface):"none")+" stale="+Surface.stale(h)
            +" frame="+frame.getExtendedState()+" connected="+panel.connected();
        if(!state.equals(previous)) System.out.println(state);
        previous=state;
    }
    private static void edt(Runnable work) throws Exception {
        SwingUtilities.invokeAndWait(work);
    }
    private static void await(BooleanSupplier condition, String reason) throws Exception {
        long end=System.nanoTime()+7_000_000_000L;
        while(!condition.getAsBoolean() && System.nanoTime()<end) Thread.sleep(40);
        check(condition.getAsBoolean(),reason+" style="+Integer.toHexString(u.GetWindowLong(h,STYLE))
            +" parent="+u.GetParent(h)+" bounds="+bounds(h));
    }
    private static HWND host(){
        for(var c:panel.getComponents()) if(c instanceof java.awt.Canvas)
            return new HWND(Native.getComponentPointer(c));
        throw new AssertionError("no canvas");
    }
    private static void attached() throws Exception {
        for(int i=0;i<80;i++){
            boolean[] ready={false};
            edt(()->ready[0]=panel.following());
            if(ready[0]) break;
            Thread.sleep(90);
        }
        edt(()->check(panel.following(),"not docked"));
        Thread.sleep(600);
        check(u.GetParent(h)==null && bounds(host()).toString().equals(bounds(h).toString()),"not fitted");
    }
    private static void desktop(int state) throws Exception {
        await(()->u.GetParent(h)==null && (u.GetWindowLong(h,STYLE)&(CHILD|VISIBLE|MAX|MIN))==(VISIBLE|state),
            "expected desktop state "+Integer.toHexString(state));
        Thread.sleep(380);
        check((u.GetWindowLong(h,STYLE)&FRAME)==FRAME,"missing native controls");
        edt(()->check(!panel.connected(),"sidebar kept ownership"));
    }
    private interface Mouse extends StdCallLibrary { HWND WindowFromPoint(long pt); }
    private static void clickMaxButton() throws Exception {
        Mouse mouse=Native.load("user32",Mouse.class);
        RECT r=bounds(h);
        POINT saved=new POINT();
        check(u.GetCursorPos(saved) && u.GetSystemMetrics(23)==0,"cannot use test mouse");
        int y=r.top+api.GetDpiForWindow(h)/6;
        for(int x=r.right-10;x>r.right-240;x-=5) {
            LPARAM xy=new LPARAM(((y&65535)<<16)|(x&65535));
            DWORDByReference result=new DWORDByReference();
            u.SendMessageTimeout(h,0x84,new WPARAM(0),xy,2,150,result);
            if(result.getValue().intValue()!=9) continue; // HTMAXBUTTON
            x-=15;
            try {
                Robot robot=new Robot();
                check(u.GetAsyncKeyState(1)>=0,"mouse busy");
                u.SetCursorPos(x,y);
                Thread.sleep(140);
                u.SendMessageTimeout(h,0x84,new WPARAM(0),
                    new LPARAM(((y&65535)<<16)|(x&65535)),2,150,result);
                POINT here=new POINT();
                check(u.GetCursorPos(here) && here.x==x && here.y==y && result.getValue().intValue()==9
                    && h.equals(mouse.WindowFromPoint(((long)y<<32)|(x&0xffffffffL))),
                    "maximize button not visible");
                robot.mousePress(InputEvent.BUTTON1_DOWN_MASK);
                try { Thread.sleep(70); } finally {robot.mouseRelease(InputEvent.BUTTON1_DOWN_MASK);}
            } finally {u.SetCursorPos(saved.x,saved.y);}
            return;
        }
        throw new IllegalStateException("no HTMAXBUTTON");
    }
    private static MONITORINFO monitor(HWND w){
        var info=new MONITORINFO();
        info.cbSize=info.size();
        check(u.GetMonitorInfo(u.MonitorFromWindow(w,2),info).booleanValue(),"monitor");
        return info;
    }
    private static void expectWorkArea(RECT work) {
        RECT actual=bounds(h);
        int tolerance=api.GetDpiForWindow(h)/5;
        check(Math.abs(actual.left-work.left)<=tolerance && Math.abs(actual.top-work.top)<=tolerance
            && Math.abs(actual.right-work.right)<=tolerance && Math.abs(actual.bottom-work.bottom)<=tolerance,
            "not maximized on host monitor "+actual+" vs "+work);
        System.out.println("PASS desktop maximize "+actual+" work area "+work);
    }
    private static void secondaryMonitorMath(){
        MONITORINFO info=new MONITORINFO();
        info.rcMonitor.left=-1920;info.rcMonitor.top=-120;
        info.rcWork.left=-1880;info.rcWork.right=0;
        info.rcWork.top=-120;info.rcWork.bottom=960;
        RECT normal=new RECT();
        normal.right=1100;normal.bottom=790;
        RECT r=Desktop.centeredPlacement(normal,info);
        check(r.left==-1530 && r.top==25 && r.right==-430 && r.bottom==815,"workspace position");
        System.out.println("PASS secondary monitor origin and side taskbar");
    }
    public static void main(String[] args) throws Exception {
        secondaryMonitorMath();
        live=Arrays.asList(args).contains("live");
        boolean mouse=Arrays.asList(args).contains("mouse");
        h=live?find():WindowFixture.start();
        check(h!=null,"no free desktop window");
        Desktop saved=new Desktop(h);
        try {
            edt(()->{
                frame=new JFrame("DoubaoDock 1.3 — window tests");
                panel=live?new DockPanel():new DockPanel(()->WindowFixture.handle,WindowFixture::launch);
                frame.add(panel);
                frame.setSize(810,740);frame.setLocationRelativeTo(null);
                frame.setVisible(true);frame.toFront();
                if(live && Arrays.asList(args).contains("trace")){trace=new javax.swing.Timer(100,e->logState());trace.start();}
            });
            attached();
            RECT work=monitor(host()).rcWork;
            if(mouse) clickMaxButton(); else u.ShowWindow(h,3);
            desktop(MAX);
            expectWorkArea(work);
            u.ShowWindow(h,9);
            desktop(0);
            if(!live) check(bounds(h).toString().equals(saved.before.toString()),"restore rectangle changed");
            System.out.println("PASS restore from maximize "+bounds(h));
            edt(()->{frame.toFront();panel.reconnect();});
            attached();
            edt(()->frame.setExtendedState(Frame.ICONIFIED));
            desktop(MIN);
            System.out.println("PASS parent minimized, independent minimized client");
            if(live) Desktop.launch(); // same launcher as the desktop shortcut
            else u.ShowWindow(h,9);
            desktop(0);
            edt(()->check((frame.getExtendedState()&Frame.ICONIFIED)!=0,"IDE unexpectedly restored"));
            check(u.IsWindowEnabled(h),"desktop disabled");
            System.out.println("PASS standalone activation while IDE minimized");
            edt(()->{frame.setExtendedState(Frame.NORMAL);frame.toFront();});
            Thread.sleep(2200);
            desktop(0);
            System.out.println("PASS no takeover when IDE returns");
            edt(panel::reconnect);
            attached();
            if(live){
                Thread.sleep(6500);
                attached();
                check(!Surface.stale(h),"reconnected view unhealthy");
                System.out.println("PASS reconnect stable for multiple surface checks");
            }
            if(!live){
                u.ShowWindow(h,3);
                desktop(MAX);
                edt(()->{frame.toFront();panel.reconnect();});
                attached();
                edt(()->frame.setExtendedState(Frame.MAXIMIZED_BOTH));
                Thread.sleep(420);
                edt(()->frame.setExtendedState(frame.getExtendedState()|Frame.ICONIFIED));
                desktop(MIN);
                u.ShowWindow(h,9);
                desktop(MAX);
                expectWorkArea(work);
                System.out.println("PASS originally maximized window restores maximized");
            }
        } finally {
            edt(()->{
                if(trace!=null) trace.stop();
                if(panel!=null) panel.dispose();
                if(frame!=null) frame.dispose();
            });
            if(!live) WindowFixture.stop();
            else if(saved.alive() && u.GetParent(h)==null){
                u.SetWindowPlacement(h,saved.placement);
                if((saved.style&VISIBLE)==0) u.ShowWindow(h,0);
                Thread.sleep(700);
                System.out.println("Restored live client "+bounds(h)+" stale="+Surface.stale(h));
            }
        }
    }
}
