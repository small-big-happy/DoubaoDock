package dock;

import com.sun.jna.Native;
import com.sun.jna.Pointer;
import com.sun.jna.win32.StdCallLibrary;
import com.sun.jna.platform.win32.*;
import com.sun.jna.platform.win32.WinDef.*;
import com.sun.jna.platform.win32.WinUser.*;
import java.awt.Toolkit;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;
import static dock.Desktop.*;

// A disposable native window in its own process. Tests do not interact with user chats.
public final class WindowFixture {
    static Process child;
    static volatile HWND handle;
    interface Capture extends StdCallLibrary {
        HWND SetCapture(HWND window);
        boolean ReleaseCapture();
    }
    static final int LAST_CHAR=0x8001, WAKE=0x8002;
    private static HWND main,view,layer;
    private static boolean hidden;
    static volatile int launches;

    static void launch() {
        HWND h=handle;
        check(h!=null && child!=null && pid(h)==child.pid(),"expected mock client");
        launches++;
        u.PostMessage(h,WAKE,new WPARAM(0),new LPARAM(0));
    }
    private static void layout() {
        RECT r=new RECT();
        if(view==null || layer==null || !u.GetClientRect(main,r) || r.right<1 || r.bottom<1) return;
        u.SetWindowPos(view,null,0,0,r.right,r.bottom,KEEP_Z);
        // A hidden browser can still resize its input HWND. Its D3D layer
        // resumes only on a real application wake, never on ShowWindow.
        if(!hidden) u.SetWindowPos(layer,null,0,0,r.right,r.bottom,KEEP_Z);
    }
    static Capture mouse;
    static int lastChar;
    static final WindowProc callback=(h,msg,w,l)->{
        if(h.equals(main)) {
            if(msg==0x10) { // WM_CLOSE from the taskbar
                hidden=true;
                u.ShowWindow(h,0);
                return new LRESULT(0);
            }
            if(msg==WAKE) {
                hidden=false;
                u.ShowWindow(h,9);
                layout();
                return new LRESULT(0);
            }
            if(msg==5) layout(); // WM_SIZE
        }
        if(mouse!=null) {
            // Reproduce Chromium's mouse capture without implicit SetFocus.
            if(msg==0x201){mouse.SetCapture(h);return new LRESULT(0);}
            if(msg==0x202){mouse.ReleaseCapture();return new LRESULT(0);}
            if(msg==0x102){lastChar=w.intValue();return new LRESULT(0);}
            if(msg==LAST_CHAR) return new LRESULT(lastChar);
        }
        if(msg==2) u.PostQuitMessage(0);
        if(msg==0x84){
            RECT rect=bounds(h);
            int y=(short)(l.longValue()>>16)-rect.top;
            if(y>=0 && y<50) return new LRESULT(2);
        }
        return u.DefWindowProc(h,msg,w,l);
    };
    public static void main(String[] args){
        Toolkit.getDefaultToolkit();
        WNDCLASSEX wc=new WNDCLASSEX();
        wc.cbSize=wc.size();
        wc.hInstance=Kernel32.INSTANCE.GetModuleHandle(null);
        wc.lpszClassName="Chrome_WidgetWin_1";
        wc.lpfnWndProc=callback;
        u.RegisterClassEx(wc);
        HWND h=u.CreateWindowEx(0,wc.lpszClassName,"Dock fixture",FRAME|VISIBLE,
                120,130,780,680,null,null,wc.hInstance,null);
        check(h!=null,"fixture create");
        main=h;
        if(args.length>0 && args[0].equals("tray")){
            wc.lpszClassName="Chrome_RenderWidgetHostHWND";
            u.RegisterClassEx(wc);
            view=u.CreateWindowEx(0,wc.lpszClassName,"",CHILD|VISIBLE,0,0,640,420,h,null,wc.hInstance,null);
            wc.lpszClassName="Intermediate D3D Window";
            u.RegisterClassEx(wc);
            layer=u.CreateWindowEx(0,wc.lpszClassName,"",CHILD|VISIBLE|0x08000000,0,0,640,420,h,null,wc.hInstance,null);
            check(view!=null && layer!=null,"mock compositor");
            layout();
        }
        if(args.length>0 && args[0].equals("focus")){
            mouse=Native.load("user32",Capture.class);
            u.CreateWindowEx(0,"EDIT","",CHILD|VISIBLE|0x800000,25,75,340,38,h,null,wc.hInstance,null);
        }
        if(args.length>0 && args[0].equals("stale")){
            wc.lpszClassName="Chrome_RenderWidgetHostHWND";
            u.RegisterClassEx(wc);
            u.CreateWindowEx(0,wc.lpszClassName,"",CHILD,0,0,640,420,h,null,wc.hInstance,null);
            HWND popup=u.CreateWindowEx(0x80,"Chrome_WidgetWin_1","Chat fixture",POPUP|VISIBLE,
                240,160,520,600,null,null,wc.hInstance,null);
            u.CreateWindowEx(0,wc.lpszClassName,"",CHILD|VISIBLE,10,10,500,580,popup,null,wc.hInstance,null);
        }
        System.out.println(Pointer.nativeValue(h.getPointer()));
        MSG m=new MSG();
        while(u.GetMessage(m,null,0,0)>0) {
            u.TranslateMessage(m);
            u.DispatchMessage(m);
        }
    }
    static HWND start() throws Exception {return start("normal");}
    static HWND start(String mode) throws Exception {
        launches=0;
        child=new ProcessBuilder(Path.of(System.getProperty("java.home"),"bin","java.exe").toString(),
            "-Djna.boot.library.path="+System.getProperty("jna.boot.library.path"),
            "-cp",System.getProperty("java.class.path"),WindowFixture.class.getName(),mode)
            .redirectError(ProcessBuilder.Redirect.INHERIT).start();
        handle=new HWND(Pointer.createConstant(Long.parseLong(child.inputReader().readLine())));
        return handle;
    }
    static void stop() throws Exception {
        handle=null;
        if(child!=null) child.destroyForcibly().waitFor(3,TimeUnit.SECONDS);
    }
}
