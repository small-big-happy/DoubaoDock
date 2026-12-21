package dock;

import com.sun.jna.Native;
import com.sun.jna.platform.win32.WinDef.*;
import com.sun.jna.platform.win32.WinUser.GUITHREADINFO;
import javax.swing.*;
import java.awt.*;
import java.awt.event.InputEvent;
import java.util.function.BooleanSupplier;
import static dock.Desktop.*;
import static dock.PanelTest.*;

// Real cross-process focus changes. Only send test characters to a verified
// fixture or this test's own frame, never to the desktop keyboard queue.
public final class FocusTest {
    private static final JTextField editor=new JTextField();
    private static HWND ide, app;
    private static Robot robot;

    private static HWND focus() {
        GUITHREADINFO info=new GUITHREADINFO();
        info.cbSize=info.size();
        check(u.GetGUIThreadInfo(0,info),"focus query");
        return info.hwndFocus;
    }
    private static void await(BooleanSupplier ready,String reason) throws Exception {
        for(int i=0;i<100;i++) {
            if(ready.getAsBoolean()) return;
            Thread.sleep(15);
        }
        throw new AssertionError(reason+" foreground="+u.GetForegroundWindow()+" focus="+focus());
    }
    private static void click(HWND target,int x,int y,int hold) throws Exception {
        check(ide.equals(u.GetForegroundWindow()) || app.equals(u.GetForegroundWindow()),"test is not active");
        DragTest.move(x,y);
        HWND hit=DragTest.mouse.WindowFromPoint(((long)y<<32)|(x&0xffffffffL));
        check(target.equals(hit),"test area obscured "+type(target)+" by "+type(hit));
        check(u.GetAsyncKeyState(1)>=0 && u.GetSystemMetrics(23)==0,"mouse busy or remapped");
        robot.mousePress(InputEvent.BUTTON1_DOWN_MASK);
        try { Thread.sleep(hold); }
        finally { robot.mouseRelease(InputEvent.BUTTON1_DOWN_MASK); }
        await(()->target.equals(focus()),"expected focus on "+type(target));
        check(u.GetAncestor(target,2).equals(u.GetForegroundWindow()),"missing native activation");
        Thread.sleep(85);
    }
    private static void typeIntoTest(HWND expected, int msg, int key, long flags) {
        HWND target=focus();
        check(expected.equals(target) && expected.equals(u.GetForegroundWindow()),"wrong focus");
        check((app.equals(target) && app.equals(WindowFixture.handle) && pid(target)==WindowFixture.child.pid())
            || (ide.equals(target) && pid(target)==ProcessHandle.current().pid()),"fixture only");
        u.PostMessage(target,msg,new WPARAM(key),new LPARAM(flags));
    }
    private static int received() {
        return u.SendMessage(app,WindowFixture.LAST_CHAR,new WPARAM(0),new LPARAM(0)).intValue();
    }
    private static void key(HWND h) {
        typeIntoTest(h,0x100,0x37,0x80001);  // WM_KEYDOWN, 7
        typeIntoTest(h,0x101,0x37,0xc0080001L);
    }
    private static void exercise() throws Exception {
        RECT box=bounds(app);
        int x=box.left+240,y=box.top+220;
        RECT outer=bounds(ide);
        int line=box.top-20;
        check(line>outer.top,"missing editor");
        click(ide,x,line,55);
        click(app,x,y,55);
        key(app);
        await(()->received()=='7',"fixture missed key");
        typeIntoTest(app,0x102,'豆',1);
        await(()->received()=='豆',"fixture missed Unicode");
        edt(()->check(editor.getText().isEmpty(),"text leaked to IDE"));
        click(ide,x,line,55);
        key(ide);
        await(()->editor.getDocument().getLength()==1,"editor missed key");
        edt(()->{check(editor.getText().equals("7"),"editor content");editor.setText("");});
        check(received()=='豆',"text leaked to client");
        System.out.println("PASS native keyboard, Unicode and editor return");
        HWND edit=u.FindWindowEx(app,null,"EDIT",null);
        check(edit!=null,"missing native edit control");
        RECT e=bounds(edit);
        click(edit,e.left+25,e.top+10,55);
        Thread.sleep(120);
        check(edit.equals(focus()),"stole focus from native edit");
        click(ide,x,line,35);
        for(int i=0;i<4;i++) {
            click(app,x,y,1);
            click(ide,x,line,1);
        }
        System.out.println("PASS native subcontrol and rapid switches");
    }
    private static long workers() {
        return Thread.getAllStackTraces().keySet().stream()
            .filter(t->t.isAlive() && t.getName().equals("DoubaoDock focus")).count();
    }
    private static void reconnectMinimized(boolean fromDock) throws Exception {
        if(fromDock) {
            RECT r=bounds(app);
            click(app,r.left+200,r.top+210,45);
        } else {
            edt(()->panel.openDesktop("已切换到桌面"));
        }
        u.ShowWindow(app,7);
        await(()->u.GetParent(app)==null && (u.GetWindowLong(app,STYLE)&MIN)!=0
            && workers()==0,"not detached and minimized");
        for(int i=0;i<50 && following();i++) Thread.sleep(50);
        edt(frame::toFront);
        await(()->ide.equals(u.GetForegroundWindow()),"IDE not active before connection");
        edt(PanelTest::clickConnect);
        verifyAttached();
        // Clicking the editor here would mask a stale foreground window.
        check(ide.equals(u.GetForegroundWindow()),"restored client stole foreground during docking");
        RECT r=bounds(app);
        click(app,r.left+200,r.top+210,45);
        Thread.sleep(450);
        check(app.equals(focus()),"editor reclaimed focus after first click");
        typeIntoTest(app,0x102,fromDock?'侧':'桌',1);
        await(()->received()==(fromDock?'侧':'桌'),"first character lost after restore");
        edt(()->check(editor.getText().isEmpty(),"first character leaked to IDE"));
        click(ide,r.left+200,r.top-20,45);
        System.out.println("PASS first click and character after minimized reconnect from "
            +(fromDock?"dock":"desktop"));
    }
    public static void main(String[] args) throws Exception {
        robot=new Robot();
        POINT original=new POINT();
        u.GetCursorPos(original);
        try {
            app=WindowFixture.start("focus");
            initial=new Desktop(app);
            edt(()->{
                frame=new JFrame("DoubaoDock focus test");
                panel=new DockPanel(()->WindowFixture.handle,WindowFixture::launch);
                for(Component c:panel.getComponents()) if(c instanceof Canvas a) canvas=a;
                editor.setPreferredSize(new Dimension(460,55));
                frame.add(editor,BorderLayout.NORTH);
                frame.add(panel,BorderLayout.CENTER);
                frame.setSize(680,560);
                frame.setLocationRelativeTo(null);
                frame.setVisible(true);
                frame.toFront();
                ide=new HWND(Native.getComponentPointer(frame));
            });
            verifyAttached();
            exercise();
            edt(()->panel.openDesktop("已切换到桌面"));
            await(()->workers()==0,"listener survived detach");
            edt(()->{frame.toFront();clickConnect();});
            verifyAttached();
            await(()->workers()==0,"native mode should not attach input threads");
            exercise();
            reconnectMinimized(true);
            reconnectMinimized(false);
        } finally {
            edt(()->{if(panel!=null)panel.dispose();if(frame!=null)frame.dispose();});
            u.SetCursorPos(original.x,original.y);
            WindowFixture.stop();
        }
        await(()->workers()==0,"listener survived disposal");
        System.out.println("PASS focus reconnect and cleanup");
    }
}
