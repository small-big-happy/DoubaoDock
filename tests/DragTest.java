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
    private static void checkSize(RECT actual,RECT expected) {
        check(actual.right-actual.left==expected.right-expected.left
            && actual.bottom-actual.top==expected.bottom-expected.top,
            "wrong desktop size: "+actual+" expected dimensions of "+expected);
    }
    static void checkGeometry() {
        RECT normal=new RECT(), work=new RECT();
        normal.left=210;normal.top=45;normal.right=1490;normal.bottom=765;
        work.left=-1920;work.top=-120;work.right=0;work.bottom=920;
        RECT centered=DragOut.dragBounds(normal,work,new POINT(-960,80),640,320,25);
        checkSize(centered,normal);
        check(centered.left==-1600 && centered.top==55,"scaled title-bar grip");
        RECT edge=DragOut.dragBounds(normal,work,new POINT(-60,-115),640,500,27);
        checkSize(edge,normal);
        check(edge.right==work.right && edge.top==work.top,"off-screen after drag");
        work.left=-1024;work.bottom=480;
        RECT limited=DragOut.dragBounds(normal,work,new POINT(-500,0),640,450,26);
        check(limited.toString().equals(work.toString()),"smaller monitor work area");
        check(normal.right-normal.left==1280 && normal.bottom-normal.top==720,"saved size mutated");
        System.out.println("PASS title grip, negative coordinates and smaller work area");
    }
    static void exercise(Desktop desktop,Canvas canvas) throws Exception {
        HWND h=desktop.h;
        check(h.equals(WindowFixture.handle),"fixture only");
        Robot robot=new Robot();
        int key=InputEvent.BUTTON1_DOWN_MASK;
        POINT old=new POINT();
        u.GetCursorPos(old);
        RECT r=bounds(h);
        RECT normal=desktop.placement.rcNormalPosition;
        int width=r.right-r.left;
        int x=r.left+Math.min(300,width*2/3),y=r.top+25;
        int grip=(int)Math.round((x-r.left)*(double)(normal.right-normal.left)/width);
        int expectedLeft=x-450-grip;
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
                    checkSize(first,normal);
                    for(int i=6;i<=30;i++) move(x-15*i,y+4*i);
                    Thread.sleep(180);
                    RECT last=bounds(h);
                    System.out.println("final drag "+last);
                    check(Math.abs((last.left-first.left)+375)<15,"lost pointer while moving");
                    POINT cursor=new POINT();
                    check(u.GetCursorPos(cursor) && cursor.x<r.left,"cursor clipped inside host");
                    check(Math.abs(last.left-expectedLeft)<=8 && Math.abs(last.top-r.top-120)<=8,
                        "wrong title-bar grip offset");
                } finally {robot.mouseRelease(key);}
            }
            Thread.sleep(450);
            RECT result=bounds(h);
            check(u.GetParent(h)==null && Math.abs(result.left-expectedLeft)<=8
                && Math.abs(result.top-r.top-120)<=8,"release position");
            check((u.GetWindowLong(h,STYLE)&(MIN|MAX))==0,"drag should produce a normal window");
            checkSize(result,normal);
            checkSize(new Desktop(h).placement.rcNormalPosition,normal);
            System.out.println("PASS drag from "+width+"x"+(r.bottom-r.top)+" to desktop "
                +(result.right-result.left)+"x"+(result.bottom-result.top));
        } finally {u.SetCursorPos(old.x,old.y);}
    }
}
