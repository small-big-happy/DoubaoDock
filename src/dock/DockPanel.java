package dock;

import java.awt.*;
import java.awt.event.HierarchyEvent;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import javax.swing.*;
import javax.swing.border.EmptyBorder;
import com.sun.jna.platform.win32.WinDef.HWND;

final class DockPanel extends JPanel {
    // All state other than the window search is confined to the Swing event thread.
    private static DockPanel owner;
    private Desktop session, parked;
    private boolean disposed, paused, busy, waiting;
    private long until;
    private CompletableFuture<HWND> search;
    private final JButton action=new JButton("连接豆包");
    private final JLabel status=new JLabel("正在查找桌面端…");
    private final JPanel header=new JPanel(new BorderLayout(8,0));
    private final Timer timer=new Timer(400,e->tick());
    private final DragOut drag=new DragOut();
    private final Timer dragTimer=new Timer(32,e->checkDrag());
    private boolean recovering;
    private long retryAfter;
    private final java.util.function.Supplier<HWND> finder;
    private final Canvas canvas=new Canvas(){
        // A foreign HWND must be detached before Windows destroys its parent.
        @Override public void removeNotify(){
            park();
            super.removeNotify();
        }
    };
    DockPanel() { this(Desktop::find); }
    DockPanel(java.util.function.Supplier<HWND> finder) {
        super(new BorderLayout());
        this.finder=finder;
        action.setEnabled(false);
        header.setBorder(new EmptyBorder(5,8,5,8));
        header.add(status,BorderLayout.CENTER);
        header.add(action,BorderLayout.EAST);
        add(header,BorderLayout.NORTH);
        canvas.setBackground(getBackground());
        canvas.setFocusable(false);
        canvas.setMinimumSize(new Dimension(1,1));
        add(canvas,BorderLayout.CENTER);
        action.addActionListener(e->{if(connected()) popOut(); else reconnect();});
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
    boolean connected(){return session!=null;}
    private void checkDrag() {
        if(disposed || paused || busy || session==null || !canvas.isShowing()) return;
        busy=true;
        try {
            if(drag.poll(session)){
                paused=true;
                release(false);
                message("已拖到桌面");
            }
        } catch(RuntimeException | LinkageError failure) {
            paused=true;
            release(false);
            if(!connected()) message("请重新连接豆包");
        } finally {
            busy=false;
        }
    }
    void popOut() {
        if(disposed || !connected() || busy || Desktop.api.IsHungAppWindow(session.h)) return;
        paused=true;
        release(true);
        if(!connected()) message("已回到桌面");
    }
    void reconnect() {
        if(disposed || busy || (connected() && Desktop.api.IsHungAppWindow(session.h))) return;
        release(false);
        if(connected()) return;
        paused=false;
        recovering=false;
        retryAfter=0;
        timer.setDelay(400);
        tick();
    }
    private void message(String text) {
        header.setVisible(true);
        status.setText(text);
        status.setToolTipText(text);
        action.setText(session==null?"连接豆包":"独立窗口");
        action.setEnabled(session!=null || paused);
    }
    private void park() {
        Desktop previous=session;
        release(false);
        if(previous!=null && session==null && !disposed && !paused && previous.alive()
                && (previous.style&(Desktop.VISIBLE|Desktop.MIN))==Desktop.VISIBLE) {
            // A removed Canvas cannot keep a live child. Minimize the restored desktop
            // window until the next connection or disposal of this project.
            Desktop.u.ShowWindow(previous.h,7);
            parked=previous;
        }
    }
    private boolean stillParked() {
        return parked!=null && parked.alive() && Desktop.u.GetParent(parked.h)==null
            && (Desktop.u.GetWindowLong(parked.h,Desktop.STYLE)&Desktop.MIN)!=0;
    }
    private void release(boolean popOut) {
        dragTimer.stop();
        drag.reset();
        search=null;
        waiting=false;
        recovering=false;
        retryAfter=0;
        if(session==null) return;
        try {
            session.restore();
            if(popOut && session.alive()) {
                if((session.style&(Desktop.MIN|Desktop.VISIBLE))!=Desktop.VISIBLE)
                    Desktop.u.ShowWindow(session.h,9);
                Desktop.u.SetForegroundWindow(session.h);
            }
            session=null;
            if(owner==this) owner=null;
        } catch(RuntimeException | LinkageError error) {
            paused=true;
            message("还原失败，请重试独立窗口");
        }
    }
    private void tick() {
        if(disposed || paused || busy || !canvas.isShowing() || canvas.getWidth()<2 || canvas.getHeight()<2) return;
        busy=true;
        try {
            if(session!=null) {
                if(!session.embedded() || (Desktop.u.GetWindowLong(session.h,Desktop.STYLE)&Desktop.VISIBLE)==0) {
                    boolean lost=!session.alive();
                    release(false);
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
                    action.setEnabled(false);
                    return;
                }
                if(header.isVisible()) header.setVisible(false);
                session.resize(false);
                return;
            }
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
                    if(h==null && start) {
                        try { Desktop.launch(); }
                        catch(java.io.IOException ex) { throw new CompletionException(ex); }
                    }
                    return h;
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
                session=new Desktop(h);
                if(stillParked() && parked.h.equals(h)) session=parked;
                parked=null;
                owner=this;
                session.attach(canvas);
                dragTimer.start();
                recovering=false;
                timer.setDelay(1800);
                header.setVisible(false);
                revalidate();
            }
        } catch(RuntimeException | LinkageError error) {
            paused=true;
            release(false);
            if(session==null) message(error instanceof IllegalStateException ? error.getMessage():"连接失败，请打开豆包后重试");
        } finally {
            busy=false;
        }
    }
    void dispose() {
        disposed=true;
        timer.stop();
        release(false);
        if(stillParked()) Desktop.u.SetWindowPlacement(parked.h,parked.placement);
        parked=null;
    }
}
