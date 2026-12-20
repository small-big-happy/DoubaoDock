package dock;

import com.sun.jna.platform.win32.Kernel32;
import com.sun.jna.platform.win32.WinDef.*;
import com.sun.jna.platform.win32.WinNT.HANDLE;
import com.sun.jna.platform.win32.WinUser.*;
import static dock.Desktop.*;

// Chromium captures the mouse without focusing its former top-level HWND after
// SetParent. Lightweight Swing controls can likewise leave focus in Chromium.
// Observe capture starts on just these two UI threads. No keyboard hook or key relay.
final class DockFocus implements AutoCloseable {
    private static final int CAPTURE_START=8, OUT_OF_CONTEXT=0, WM_QUIT=0x12;
    private static final int MOVE_OR_MENU=0x1e, MAX_EVENT_AGE_MS=250;
    private final HWND client, host, frame;
    private final int clientPid, framePid, clientThread, frameThread;
    private volatile boolean closed, failed;
    private volatile int pump;
    private final WinEventProc listener=(hook,event,window,object,child,thread,time)->{
        if(!closed && window!=null) {
            try { onCapture(window,time.intValue()); }
            catch(RuntimeException | LinkageError error) { failed=true; }
        }
    };

    DockFocus(HWND client, HWND host) {
        this.client=client;
        this.host=host;
        frame=u.GetAncestor(host,2); // GA_ROOT
        clientPid=pid(client);
        framePid=frame==null?0:pid(frame);
        clientThread=u.GetWindowThreadProcessId(client,null);
        frameThread=frame==null?0:u.GetWindowThreadProcessId(frame,null);
        // A zero process or thread would widen the scope of the event subscription.
        if(clientPid==0 || framePid==0 || clientThread==0 || frameThread==0) {
            failed=true;
            return;
        }
        Thread worker=new Thread(this::listen,"DoubaoDock focus");
        worker.setDaemon(true);
        worker.start();
    }

    boolean failed() { return failed; }

    private void listen() {
        HANDLE app=null, ide=null;
        try {
            MSG msg=new MSG();
            u.PeekMessage(msg,null,0,0,0); // create the message queue before publishing its id
            pump=Kernel32.INSTANCE.GetCurrentThreadId();
            if(closed) return;
            app=u.SetWinEventHook(CAPTURE_START,CAPTURE_START,null,listener,clientPid,clientThread,OUT_OF_CONTEXT);
            ide=u.SetWinEventHook(CAPTURE_START,CAPTURE_START,null,listener,framePid,frameThread,OUT_OF_CONTEXT);
            if(app==null || ide==null) return;
            while(!closed && u.GetMessage(msg,null,0,0)>0) {
                u.TranslateMessage(msg);
                u.DispatchMessage(msg);
            }
        } catch(RuntimeException | LinkageError error) {
            failed=true;
        } finally {
            pump=0;
            if(!closed) failed=true;
            if(ide!=null) u.UnhookWinEvent(ide);
            if(app!=null) u.UnhookWinEvent(app);
            java.lang.ref.Reference.reachabilityFence(listener);
        }
    }

    private boolean inside(HWND window) {
        return window!=null && (client.equals(window) || api.IsChild(client,window));
    }

    private boolean active() {
        return !closed && frame.equals(u.GetForegroundWindow())
            && host.equals(u.GetParent(client)) && frame.equals(u.GetAncestor(host,2))
            && pid(client)==clientPid && pid(frame)==framePid
            && u.IsWindowVisible(client) && u.IsWindowEnabled(client) && u.IsWindowEnabled(frame)
            && (u.GetWindowLong(client,STYLE)&(CHILD|MIN|MAX))==CHILD
            && (u.GetWindowLong(frame,STYLE)&MIN)==0;
    }

    private void onCapture(HWND window,int time) {
        boolean toClient=inside(window);
        if(!toClient && !frame.equals(window)) return;
        if(Integer.compareUnsigned(Kernel32.INSTANCE.GetTickCount()-time,MAX_EVENT_AGE_MS)>0 || !active()) return;
        GUITHREADINFO info=new GUITHREADINFO();
        info.cbSize=info.size();
        if(!u.GetGUIThreadInfo(0,info) || !frame.equals(info.hwndActive)
            || (info.flags&MOVE_OR_MENU)!=0 || (info.hwndCapture!=null && !window.equals(info.hwndCapture))) return;
        HWND from=info.hwndFocus;
        if(toClient ? !(frame.equals(from) || host.equals(from)) : !inside(from)) return;
        POINT point=new POINT();
        if(!u.GetCursorPos(point)) return;
        HWND hit=api.WindowFromPoint(((long)point.y<<32)|(point.x&0xffffffffL));
        if(toClient ? !inside(hit) : !frame.equals(hit)) return;
        if(api.IsHungAppWindow(client) || api.IsHungAppWindow(frame)) return;

        // Only the event pump needs temporary access to the target input queue.
        // Recheck after attaching so a later click or Alt+Tab always wins.
        DWORD here=new DWORD(pump), there=new DWORD(toClient?clientThread:frameThread);
        if(!u.AttachThreadInput(here,there,true)) {
            if(active()) failed=true;
            return;
        }
        try {
            if(active() && from.equals(api.GetFocus())) {
                u.SetFocus(toClient?client:frame);
                // A failed transfer must not silently leave typing in the other app.
                if(from.equals(api.GetFocus()) && active()) failed=true;
            }
        } finally {
            if(!u.AttachThreadInput(here,there,false) && active()) failed=true;
        }
    }

    @Override public void close() {
        closed=true;
        int id=pump;
        if(id!=0) u.PostThreadMessage(id,WM_QUIT,new WPARAM(0),new LPARAM(0));
    }
}
