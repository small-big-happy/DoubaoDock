package dock;

import com.intellij.icons.AllIcons;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.project.DumbAware;
import com.intellij.openapi.project.DumbAwareAction;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.wm.ToolWindow;
import com.intellij.openapi.wm.ToolWindowFactory;
import com.intellij.ui.content.ContentFactory;
import java.util.List;

public final class DockFactory implements ToolWindowFactory, DumbAware {
    @Override public void createToolWindowContent(Project project, ToolWindow window) {
        DockPanel panel=new DockPanel();
        var content=ContentFactory.getInstance().createContent(panel,"",false);
        content.setDisposer(panel::dispose);
        window.getContentManager().addContent(content);
        window.setTitleActions(List.of(
            new DumbAwareAction("重新连接豆包","重新查找并嵌入桌面客户端",AllIcons.Actions.Refresh) {
                @Override public void actionPerformed(AnActionEvent e) {panel.reconnect();}
            }
        ));
    }
}
