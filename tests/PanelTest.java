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
    static void verifyAttached() throws Exception {
        for(int i=0;i<30 && u.GetParent(initial.h)==null;i++) Thread.sleep(200);
        Thread.sleep(550);
        edt(()->{
            var host=new com.sun.jna.platform.win32.WinDef.HWND(com.sun.jna.Native.getComponentPointer(canvas));
            check(host.equals(u.GetParent(initial.h)),"wrong parent");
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
        var h=mock?WindowFixture.start():find();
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
                panel=mock?new DockPanel(()->WindowFixture.handle):new DockPanel();
                for(Component c:panel.getComponents()){
                    if(c instanceof Canvas a) canvas=a;

                }
                frame.add(panel);frame.setSize(760,650);frame.setLocationRelativeTo(null);frame.setVisible(true);
            });
            verifyAttached();
            if(mock && java.util.Arrays.asList(args).contains("drag")){
                DragTest.exercise(initial.h,canvas);
                u.SetWindowPlacement(h,initial.placement);
                Thread.sleep(450);
                edt(panel::reconnect);
                verifyAttached();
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
            edt(panel::popOut);
            Thread.sleep(500);
            check(u.GetParent(h)==null && u.IsWindowVisible(h) && (u.GetWindowLong(h,STYLE)&MIN)==0,"pop-out");
            System.out.println("PASS pop-out");
            u.SetWindowPlacement(h,initial.placement);
            Thread.sleep(450);
            edt(panel::reconnect);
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
                check(Surface.stale(root),"hidden input not detected");
                var popup=Surface.chatPopup(pid(root));
                check(popup!=null && !Surface.stale(popup),"usable popup not found");
                var start=bounds(popup);
                edt(()->{
                    panel=new DockPanel(()->WindowFixture.handle);
                    frame.add(panel);
                    frame.validate();
                    frame.toFront();
                });
                Thread.sleep(5800);
                edt(()->{
                    check(panel.inPopupMode(),"fallback failed");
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
