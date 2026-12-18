package dock;

import java.awt.Canvas;
import java.awt.Robot;
import java.awt.event.InputEvent;
import com.sun.jna.Native;
import com.sun.jna.platform.win32.WinDef.*;
import com.sun.jna.win32.StdCallLibrary;
import static dock.Desktop.*;

final class DragTest {
    interface Mouse extends StdCallLibrary { HWND WindowFromPoint(long pt); }
    static final Mouse mouse=Native.load("user32", Mouse.class);
    static void move(int x,int y) throws Exception {
        u.SetCursorPos(x,y);
        Thread.sleep(70);
    }
    static void exercise(HWND h,Canvas canvas) throws Exception {
        check(h.equals(WindowFixture.handle),"fixture only");
        Robot robot=new Robot();
        int key=InputEvent.BUTTON1_DOWN_MASK;
        POINT old=new POINT();
        u.GetCursorPos(old);
        RECT r=bounds(h);
        int x=r.left+300,y=r.top+25;
        HWND parent=new HWND(Native.getComponentPointer(canvas));
        try {
            for(int offset:new int[]{170,0}){
                move(x,y+offset);
                check(h.equals(mouse.WindowFromPoint(((long)(y+offset)<<32)|(x&0xffffffffL))),"test window obscured");
                check(u.GetAsyncKeyState(1)>=0 && u.GetSystemMetrics(23)==0,"mouse busy or remapped");
                robot.mousePress(key);
                try {
                    Thread.sleep(130);
                    check(parent.equals(u.GetParent(h)),"detached on click");
                    for(int i=1;i<=5;i++) move(x-15*i,y+offset+4*i);
                    if(offset>0){
                        check(parent.equals(u.GetParent(h)),"detached on content drag");
                        System.out.println("PASS content drag");
                        continue;
                    }
                    Thread.sleep(240);
                    System.out.println("during drag "+bounds(h)+" parent="+u.GetParent(h));
                    check(u.GetParent(h)==null,"still attached while moving");
                    RECT first=bounds(h);
                    for(int i=6;i<=30;i++) move(x-15*i,y+4*i);
                    Thread.sleep(180);
                    RECT last=bounds(h);
                    System.out.println("final drag "+last);
                    check(Math.abs((last.left-first.left)+375)<15,"lost pointer while moving");
                    POINT cursor=new POINT();
                    check(u.GetCursorPos(cursor) && cursor.x<r.left,"cursor clipped inside host");
                    check(Math.abs(last.left-(r.left-450))<25,"wrong grip offset");
                } finally {robot.mouseRelease(key);}
            }
            Thread.sleep(450);
            check(u.GetParent(h)==null && Math.abs(bounds(h).left-(r.left-450))<25,"release position");
            System.out.println("PASS drag to desktop");
        } finally {u.SetCursorPos(old.x,old.y);}
    }
}
