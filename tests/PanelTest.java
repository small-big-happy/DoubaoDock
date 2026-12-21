package dock;

import javax.swing.*;
import java.awt.*;
import static dock.Desktop.*;

public final class PanelTest {
    static JFrame frame;
    static DockPanel panel;
    static Canvas canvas;

    static Desktop initial;
    static void edt(Runnable r) throws Exception { SwingUtilities.invokeAndWait(r); }
    static JButton connectionButton() {
        JPanel header=(JPanel)((BorderLayout)panel.getLayout()).getLayoutComponent(BorderLayout.NORTH);
        JButton connect=(JButton)((BorderLayout)header.getLayout()).getLayoutComponent(BorderLayout.EAST);
        check("连接豆包".equals(connect.getText()),"unexpected sidebar action");
        return connect;
    }
    static void clickConnect() {
        JButton connect=connectionButton();
        check(connect.isShowing() && connect.isEnabled(),"missing reconnect button");
        connect.doClick(0);
    }
    static boolean following() throws Exception {
        boolean[] ready={false};
        edt(()->ready[0]=panel.following());
        return ready[0];
    }
    static void verifyAttached() throws Exception {
        for(int i=0;i<40 && !following();i++) Thread.sleep(200);
        Thread.sleep(550);
        edt(()->{
            var host=new com.sun.jna.platform.win32.WinDef.HWND(com.sun.jna.Native.getComponentPointer(canvas));
            check(panel.following() && u.GetParent(initial.h)==null,"expected native top-level client");
            check((u.GetWindowLong(initial.h,STYLE)&CHILD)==0,"unexpected child style");
            check(!connectionButton().isVisible(),"extra button while docked");
            check(bounds(host).toString().equals(bounds(initial.h).toString()),"wrong size");
            System.out.println("PASS attached at "+bounds(host));
        });
    }
    static void verifyRestored() throws Exception {
        Thread.sleep(420);
        var now=new Desktop(initial.h);
        System.out.println("restored: "+now.placement.rcNormalPosition+" show="+now.placement.showCmd);
        check(now.style==initial.style && now.ex==initial.ex,"wrong style");
        check(now.placement.rcNormalPosition.toString().equals(initial.placement.rcNormalPosition.toString()),"wrong position");
        check(now.placement.showCmd==initial.placement.showCmd,"wrong state");
    }
    public static void main(String[] args) throws Exception {
        boolean mock=java.util.Arrays.asList(args).contains("mock");
        boolean drag=java.util.Arrays.asList(args).contains("drag");
        var h=mock?WindowFixture.start(drag?"normal":"tray"):find();
        check(h!=null,"Please start Doubao");
        Desktop saved=new Desktop(h);
        boolean normal=java.util.Arrays.asList(args).contains("normal");
        if(normal){u.ShowWindow(h,9);Thread.sleep(350);}
        if(mock && !normal){u.ShowWindow(h,7);Thread.sleep(350);}
        initial=new Desktop(h);
        System.out.println("before "+initial.placement.rcNormalPosition+" show="+initial.placement.showCmd);
        try {
            edt(()->{
                frame=new JFrame("Doubao plugin test");
                panel=mock?new DockPanel(()->WindowFixture.handle,WindowFixture::launch):new DockPanel();
                for(Component c:panel.getComponents()){
                    if(c instanceof Canvas a) canvas=a;

                }
                frame.add(panel);frame.setSize(760,650);frame.setLocationRelativeTo(null);frame.setVisible(true);
            });
            verifyAttached();
            if(mock && drag){
                DragTest.checkGeometry();
                edt(()->frame.setSize(395,710));
                verifyAttached();
                DragTest.exercise(initial,canvas);
                // A user resize between connections must replace the old dimensions,
                // even when the next connection starts from a maximized window.
                check(u.SetWindowPos(h,null,150,160,1010,565,KEEP_Z),"fixture resize");
                u.ShowWindow(h,3);
                Thread.sleep(400);
                Desktop maximized=new Desktop(h);
                check((maximized.style&MAX)!=0,"fixture not maximized");
                edt(()->{frame.toFront();clickConnect();});
                verifyAttached();
                DragTest.exercise(maximized,canvas);
                u.SetWindowPlacement(h,initial.placement);
                Thread.sleep(450);
                edt(PanelTest::clickConnect);
                verifyAttached();
            }
            if(mock){
                for(int n=0;n<3;n++){
                    check(pid(h)==WindowFixture.child.pid(),"wrong fixture");
                    u.PostMessage(h,0x112,new com.sun.jna.platform.win32.WinDef.WPARAM(0xf060),
                        new com.sun.jna.platform.win32.WinDef.LPARAM(0)); // SC_CLOSE
                    for(int i=0;i<50 && following();i++) Thread.sleep(50);
                    check(!u.IsWindowVisible(h) && (u.GetWindowLong(h,STYLE)&MIN)==0,
                        "taskbar close was converted to a visible/minimized window");
                    check(new Desktop(h).placement.rcNormalPosition.toString().equals(
                        initial.placement.rcNormalPosition.toString()),"lost desktop bounds on hide");
                    int width=620+n*50;
                    edt(()->{
                        check(!panel.connected(),"tray close ignored");
                        frame.setSize(width,580);
                        clickConnect();
                    });
                    verifyAttached();
                    check(WindowFixture.launches==n+1,"expected one launcher request per tray close");
                    if(!drag) {
                        var layer=u.FindWindowEx(h,null,"Intermediate D3D Window",null);
                        var view=Surface.input(h);
                        check(layer!=null && view!=null && bounds(layer).toString().equals(bounds(view).toString()),
                            "renderer stayed frozen after reconnect");
                        check(!Surface.stale(h),"live compositor flagged");
                        var box=bounds(layer);
                        check(u.SetWindowPos(layer,null,0,0,box.right-box.left,box.bottom-box.top-125,
                            KEEP_Z),"resize compositor");
                        check(Surface.stale(h),"missed frozen top-level D3D layer");
                        check(u.SetWindowPos(layer,null,0,0,box.right-box.left,box.bottom-box.top,
                            KEEP_Z),"restore compositor");
                    }
                    check(u.IsWindowVisible(h) && (u.GetWindowLong(h,STYLE)&MIN)==0,"client not restored");
                }
                System.out.println("PASS repeated tray close and reconnect");
            }
            edt(()->frame.setSize(495,570));
            verifyAttached();
            edt(()->panel.setVisible(false));
            if((initial.style&(MIN|VISIBLE))==VISIBLE){
                Thread.sleep(400);
                check(u.GetParent(h)==null && (u.GetWindowLong(h,STYLE)&MIN)!=0,"not minimized on hide");
                System.out.println("PASS minimized on hide");
            } else verifyRestored();
            edt(()->panel.setVisible(true));
            verifyAttached();
            edt(()->panel.openDesktop("已切换到桌面"));
            Thread.sleep(500);
            check(u.GetParent(h)==null && u.IsWindowVisible(h) && (u.GetWindowLong(h,STYLE)&MIN)==0,"pop-out");
            System.out.println("PASS pop-out");
            u.SetWindowPlacement(h,initial.placement);
            Thread.sleep(450);
            edt(PanelTest::clickConnect);
            verifyAttached();
            edt(panel::reconnect);
            Thread.sleep(1200);
            verifyAttached();
            if(mock){
                WindowFixture.stop();
                initial=new Desktop(WindowFixture.start());
                verifyAttached();
                System.out.println("PASS automatic recovery");
            }
            edt(()->{frame.remove(panel);panel.dispose();});
            verifyRestored();
            System.out.println("PASS lifecycle");
            if(mock){
                WindowFixture.stop();
                var root=WindowFixture.start("stale");
                check(Surface.oversized(1214,1688,3840,2088),"missed stale drawing layer");
                check(!Surface.oversized(1214,1688,1215,1689),"small border difference");
                check(Surface.undersized(1248,1856,1009,1284),"missed undersized compositor layer");
                check(!Surface.undersized(1010,1229,1009,1284),"healthy layer flagged");
                check(Surface.stale(root),"hidden input not detected");
                var popup=Surface.chatPopup(pid(root));
                check(popup!=null && !Surface.stale(popup),"usable popup not found");
                var start=bounds(popup);
                edt(()->{
                    panel=new DockPanel(()->WindowFixture.handle,WindowFixture::launch);
                    frame.add(panel);
                    frame.validate();
                    frame.toFront();
                });
                // The popup only follows an active IDE or an active chat. Starting
                // the separate fixture process can take activation away from AWT.
                for(int i=0;i<80;i++){
                    Thread.sleep(100);
                    boolean[] ready={false};
                    edt(()->ready[0]=panel.inPopupMode());
                    if(!ready[0]) continue;
                    if(bounds(popup).left!=start.left) break;
                    if(i%10==0) {
                        var ide=new com.sun.jna.platform.win32.WinDef.HWND(com.sun.jna.Native.getComponentPointer(frame));
                        var active=u.GetForegroundWindow();
                        System.out.println("Popup waiting for activation, IDE="+ide.equals(active)
                            +" chat="+popup.equals(active));
                        u.SetForegroundWindow(ide);
                    }
                }
                edt(()->{
                    check(panel.inPopupMode(),"fallback failed");
                    check(!connectionButton().isVisible(),"extra button in popup mode");
                    check(u.GetParent(root)==null && u.GetParent(popup)==null,"reparented stale content");
                    check(bounds(popup).left!=start.left,"popup did not follow panel");
                    panel.dispose();
                });
                check(bounds(popup).left==start.left,"popup position not restored");
                System.out.println("PASS stale input fallback");
            }
        } finally {
            edt(()->{if(panel!=null) panel.dispose();if(frame!=null)frame.dispose();});
            if(mock) WindowFixture.stop();
            else if(initial.alive() && u.GetParent(h)==null) u.SetWindowPlacement(h,saved.placement);
        }
    }
}
