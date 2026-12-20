package dock;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.project.DumbAwareAction;
import com.intellij.openapi.wm.ToolWindowManager;

public final class ToggleDock extends DumbAwareAction {
    @Override public void actionPerformed(AnActionEvent event) {
        var project=event.getProject();
        if(project==null) return;
        var window=ToolWindowManager.getInstance(project).getToolWindow("豆包");
        if(window==null) return;
        if(window.isVisible()) window.hide();
        else window.activate(null);
    }
}
