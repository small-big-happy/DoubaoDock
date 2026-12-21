package dock;

import java.awt.*;
import java.awt.event.HierarchyEvent;
import java.awt.event.WindowStateListener;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import javax.swing.*;
import javax.swing.border.EmptyBorder;
import com.sun.jna.platform.win32.WinDef.HWND;
import dock.Desktop.Exit;

final class DockPanel extends JPanel {
    // All state other than the window search is confined to the Swing event thread.
    private static DockPanel owner;
    private Desktop session, parked;
    private ChatPopup popup;
    private boolean preparing;
    private long readyAfter, staleSince;
    private int waitingForPopup;
    private static final long SURFACE_GRACE_NS=3_000_000_000L;
    private boolean disposed, paused, busy, waiting;
    private long until;
    private CompletableFuture<HWND> search;
    private final JButton connectButton=new JButton("连接豆包");
    private final JLabel status=new JLabel("正在查找桌面端…");
    private final JPanel header=new JPanel(new BorderLayout(8,0));
    private final Timer timer=new Timer(400,e->tick());
    private final DragOut drag=new DragOut();
    private final Timer dragTimer=new Timer(32,e->checkDrag());
    private boolean recovering;
    private long retryAfter;
    interface Launcher { void launch() throws java.io.IOException; }
    private final java.util.function.Supplier<HWND> finder;
    private final Launcher launcher;
    private Window hostWindow;
    private final WindowStateListener hostListener=e->{
        if((e.getNewState()&Frame.ICONIFIED)!=0 && (e.getOldState()&Frame.ICONIFIED)==0)
            onHostMinimized(e.getWindow());
    };
    private void watchHost(Window window) {
        if(hostWindow==window) return;
        if(hostWindow!=null) hostWindow.removeWindowStateListener(hostListener);
        hostWindow=window;
        if(window!=null) window.addWindowStateListener(hostListener);
    }
    private final Canvas canvas=new Canvas(){
        @Override public void addNotify(){
            super.addNotify();
            if(!disposed) watchHost(SwingUtilities.getWindowAncestor(this));
        }
        // Stop tracking before the native canvas goes away.
        @Override public void removeNotify(){
            park();
            watchHost(null);
            super.removeNotify();
        }
    };
    DockPanel() { this(Desktop::find,Desktop::launch); }
    DockPanel(java.util.function.Supplier<HWND> finder, Launcher launcher) {
        super(new BorderLayout());
        this.finder=finder;
        this.launcher=launcher;
        connectButton.setEnabled(false);
        header.setBorder(new EmptyBorder(5,8,5,8));
        header.add(status,BorderLayout.CENTER);
        header.add(connectButton,BorderLayout.EAST);
        add(header,BorderLayout.NORTH);
        canvas.setBackground(getBackground());
        canvas.setFocusable(false);
        canvas.setMinimumSize(new Dimension(1,1));
        add(canvas,BorderLayout.CENTER);
        connectButton.addActionListener(e->reconnect());
        canvas.addComponentListener(new java.awt.event.ComponentAdapter() {
            @Override public void componentResized(java.awt.event.ComponentEvent event) {
                if(connected()) tick();
            }
        });
        canvas.addHierarchyListener(e->{
            if((e.getChangeFlags()&HierarchyEvent.SHOWING_CHANGED)==0) return;
            if(canvas.isShowing() && !disposed) {
                timer.setDelay(400);
                timer.start();
                SwingUtilities.invokeLater(this::tick);
            } else {
                timer.stop();
                park();
            }
        });
    }
    boolean connected(){return session!=null || popup!=null;}
    boolean following(){return session!=null && !preparing && session.docked();}
    boolean inPopupMode(){return popup!=null;}
    private boolean iconified(){
        return hostWindow instanceof Frame f && (f.getExtendedState()&Frame.ICONIFIED)!=0;
    }
    private void onHostMinimized(Window window) {
        if(disposed || window!=hostWindow || paused) return;
        if(busy){
            SwingUtilities.invokeLater(()->onHostMinimized(window));
            return;
        }
        if(connected() || search!=null || waiting || recovering || waitingForPopup!=0 || parked!=null)
            leaveForDesktop(Exit.MINIMIZE);
    }
    private void leaveForDesktop(Exit exit) {
        paused=true;
        parked=null;
        release(exit);
        if(!connected()) message(exit==Exit.MAXIMIZE?"豆包已在桌面最大化":"豆包已收起，可单独打开");
    }
    // A tray close clears WS_VISIBLE without necessarily setting WS_MINIMIZE.
    private boolean desktopRequested(){
        if(iconified()){
            leaveForDesktop(Exit.MINIMIZE);
            return true;
        }
        if(session==null) return false;
        int flags=Desktop.u.GetWindowLong(session.h,Desktop.STYLE);
        if(!session.docked()) return false;
        if((flags&Desktop.VISIBLE)==0) {
            leaveForDesktop(Exit.RESTORE);
            return true;
        }
        if(preparing || (flags&(Desktop.MAX|Desktop.MIN))==0) return false;
        leaveForDesktop((flags&Desktop.MIN)!=0?Exit.MINIMIZE:Exit.MAXIMIZE);
        return true;
    }
    private void checkDrag() {
        if(disposed || paused || busy || session==null) return;
        busy=true;
        try {
            if(desktopRequested() || !canvas.isShowing()) return;
            if(drag.poll(session)){
                paused=true;
                release(Exit.RESTORE);
                message("已拖到桌面");
            } else if(!drag.tracking()) session.follow();
        } catch(RuntimeException | LinkageError failure) {
            paused=true;
            release(Exit.RESTORE);
            if(!connected()) message("请重新连接豆包");
        } finally {
            busy=false;
        }
    }
    void openDesktop(String reason) {
        paused=true;
        release(Exit.OPEN);
        if(!connected()) message(reason);
    }
    void reconnect() {
        if(disposed || busy || (session!=null && Desktop.api.IsHungAppWindow(session.h))) return;
        release(Exit.RESTORE);
        if(connected()) return;
        paused=false;
        recovering=false;
        retryAfter=0;
        timer.setDelay(400);
        // A tick may already be pending with the idle (1800 ms) delay. Restarting
        // makes the button react immediately instead of waiting for that tick.
        timer.restart();
        tick();
    }
    private void message(String text) {
        header.setVisible(true);
        status.setText(text);
        status.setToolTipText(text);
        connectButton.setVisible(!connected() || paused);
        connectButton.setEnabled(paused || waitingForPopup!=0);
    }
    private void park() {
        if(!disposed && !paused && connected() && iconified()){
            leaveForDesktop(Exit.MINIMIZE);
            return;
        }
        Desktop previous=session;
        // Decide from the live window, not from the style saved when the session
        // was created. A session that started while the client was minimized keeps
        // MIN in its original style even after the dock has restored it.
        boolean visible=previous!=null && previous.alive()
            && (Desktop.u.GetWindowLong(previous.h,Desktop.STYLE)
                &(Desktop.VISIBLE|Desktop.MIN))==Desktop.VISIBLE;
        release(Exit.RESTORE);
        if(visible && session==null && !disposed && !paused && previous.alive()) {
            // Park the desktop window while the tool window is hidden.
            Desktop.u.ShowWindow(previous.h,7);
            parked=previous;
        }
    }
    private boolean stillParked() {
        return parked!=null && parked.alive() && Desktop.u.GetParent(parked.h)==null
            && Desktop.u.IsWindowVisible(parked.h)
            && (Desktop.u.GetWindowLong(parked.h,Desktop.STYLE)&Desktop.MIN)!=0;
    }
    private void release(Exit exit) {
        dragTimer.stop();
        drag.reset();
        search=null;
        waiting=false;
        recovering=false;
        retryAfter=0;
        preparing=false;
        staleSince=0;
        waitingForPopup=0;
        if(popup!=null) {
            popup.release(exit);
            popup=null;
        }
        if(owner==this && session==null) owner=null;
        if(session==null) return;
        try {
            session.release(exit);
            session=null;
            if(owner==this) owner=null;
        } catch(RuntimeException | LinkageError error) {
            paused=true;
            message("还原失败，请重新连接豆包");
        }
    }
    private void startFallback(){
        Desktop unhealthy=session;
        release(Exit.RESTORE);
        if(session!=null) return;
        if(unhealthy.alive() && (Desktop.u.GetWindowLong(unhealthy.h,Desktop.STYLE)
            &(Desktop.VISIBLE|Desktop.MIN))==Desktop.VISIBLE)
            Desktop.u.ShowWindow(unhealthy.h,7);
        waitingForPopup=unhealthy.process;
        owner=this;
        timer.setDelay(800);
        message("画面未刷新，请从任务栏关闭豆包窗口后再连接，或打开对话浮窗");
        findPopup();
    }
    private void findPopup() {
        HWND h=Surface.chatPopup(waitingForPopup);
        if(h==null) {
            if(ProcessHandle.of(waitingForPopup).isEmpty()) {
                release(Exit.RESTORE);
                recovering=true;
                timer.setDelay(400);
            }
            return;
        }
        popup=new ChatPopup(h,new HWND(com.sun.jna.Native.getComponentPointer(canvas)));
        waitingForPopup=0;
        timer.setDelay(90);
        message("兼容模式 · 对话浮窗");
        popup.follow();
    }
    private void updateSession() {
        if(!session.alive() || (!preparing && (!session.docked()
            || (Desktop.u.GetWindowLong(session.h,Desktop.STYLE)&Desktop.VISIBLE)==0))) {
            boolean lost=!session.alive();
            release(Exit.RESTORE);
            if(connected()) return;
            paused=!lost;
            recovering=lost;
            retryAfter=System.nanoTime()+1_500_000_000L;
            timer.setDelay(400);
            message(lost?"连接中断，正在重新查找…":"豆包已收起，可重新连接");
            return;
        }
        if(Desktop.api.IsHungAppWindow(session.h)) {
            message("正在等待豆包响应…");
            return;
        }
        if(Surface.frameIconified(session.host)){
            leaveForDesktop(Exit.MINIMIZE);
            return;
        }
        if(!Desktop.u.IsWindowVisible(session.host)) {staleSince=0;return;}
        long now=System.nanoTime();
        if(preparing && now<readyAfter) return;
        if(Surface.stale(session.h)) {
            if(staleSince==0) staleSince=now;
            if(now-staleSince>=SURFACE_GRACE_NS) startFallback();
            return;
        }
        staleSince=0;
        if(preparing){
            session.follow();
            preparing=false;
            dragTimer.start();
            recovering=false;
            timer.setDelay(1800);
        }
        if(header.isVisible()){
            header.setVisible(false);
            revalidate();
        }
    }
    private void tick() {
        if(disposed || paused || busy || !canvas.isShowing() || canvas.getWidth()<2 || canvas.getHeight()<2) return;
        busy=true;
        try {
            if(desktopRequested()) return;
            if(popup!=null){
                if(!popup.follow()) openDesktop("已解除浮窗停靠");
                return;
            }
            if(waitingForPopup!=0){findPopup();return;}
            if(session!=null){updateSession();return;}
            if(owner!=null && owner!=this) {
                paused=true;
                message("请先收起其他项目的豆包侧栏");
                return;
            }
            if(System.nanoTime()<retryAfter) return;
            if(search==null) {
                message(recovering?"正在等待豆包恢复…":waiting?"正在启动豆包…":"正在查找桌面端…");
                boolean start=!waiting && !recovering;
                search=CompletableFuture.supplyAsync(()->{
                    HWND h=finder.get();
                    // A hidden HWND may survive a taskbar close. Only the app's
                    // own launcher can resume both the browser and its renderer.
                    // Re-enumerate after launch, as the app may replace the HWND.
                    if(h!=null && Desktop.u.IsWindowVisible(h)) return h;
                    if(start) {
                        try { launcher.launch(); }
                        catch(java.io.IOException ex) { throw new CompletionException(ex); }
                    }
                    return null;
                });
            } else if(search.isDone()) {
                HWND h=search.join();
                search=null;
                if(h==null) {
                    if(!waiting) until=System.nanoTime()+(recovering?8_000_000_000L:20_000_000_000L);
                    waiting=true;
                    if(System.nanoTime()>until) throw new IllegalStateException("请打开豆包聊天窗口后重试");
                    return;
                }
                if(!Desktop.u.IsWindowVisible(h)) {
                    paused=true;
                    message("豆包已收起，可重新连接");
                    return;
                }
                session=new Desktop(h);
                if(stillParked() && parked.h.equals(h)) session=parked;
                parked=null;
                owner=this;
                if((Desktop.u.GetWindowLong(h,Desktop.STYLE)&Desktop.MIN)!=0
                    && Surface.stale(h) && Surface.chatPopup(session.process)!=null){
                    startFallback();
                    return;
                }
                session.prepare(canvas);
                preparing=true;
                readyAfter=System.nanoTime()+350_000_000L;
                message("正在检查豆包显示…");
            }
        } catch(RuntimeException | LinkageError error) {
            paused=true;
            release(Exit.RESTORE);
            if(session==null) message(error instanceof IllegalStateException ? error.getMessage():"连接失败，请打开豆包后重试");
        } finally {
            busy=false;
        }
    }
    void dispose() {
        disposed=true;
        watchHost(null);
        timer.stop();
        release(Exit.RESTORE);
        if(stillParked()) Desktop.u.SetWindowPlacement(parked.h,parked.placement);
        parked=null;
    }
}
