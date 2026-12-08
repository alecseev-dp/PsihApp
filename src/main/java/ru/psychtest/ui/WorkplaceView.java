package ru.psychtest.ui;

import javafx.geometry.Insets;
import javafx.scene.control.Button;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.Node;
import javafx.scene.control.Label;
import ru.psychtest.model.StaffUser;

public final class WorkplaceView extends BorderPane {
    private final StaffUser user;
    private final Runnable onLogout;
    private final TabPane tabs = new TabPane();
    private final Tab testTab = new Tab("Тестирование");
    private final HBox workplaceToolbar;

    public WorkplaceView(StaffUser user, Runnable onLogout) {
        this.user = user;
        this.onLogout = onLogout;
        workplaceToolbar = toolbar();
        setTop(workplaceToolbar);
        tabs.getTabs().addAll(
                new Tab("Обследуемые", scrollable(new RespondentView(user))),
                testTab,
                new Tab("История", scrollable(new HistoryView())));
        if (user.hasRole("ADMIN")) {
            tabs.getTabs().add(new Tab("Сотрудники", scrollable(new StaffManagementView())));
        }
        if (user.hasRole("SPECIALIST")) {
            tabs.getTabs().add(new Tab("Верификация", scrollable(new VerificationView(user))));
        }
        for (Tab tab : tabs.getTabs()) {
            tab.setClosable(false);
        }
        setTestContent(newTestLaunchView());
        testTab.selectedProperty().addListener((observable, wasSelected, isSelected) -> {
            if (isSelected
                    && testTab.getContent() instanceof ScrollPane scrollPane
                    && scrollPane.getContent() instanceof TestLaunchView launchView) {
                launchView.refreshRespondents();
            }
        });
        setCenter(tabs);
    }

    private HBox toolbar() {
        Label identity = new Label(user.fullName()
                + (user.hasRole("ADMIN") ? " (администратор)" : " (специалист)"));
        Button logout = new Button("Выйти из аккаунта");
        logout.setOnAction(event -> onLogout.run());
        HBox bar = new HBox(12, identity, logout);
        bar.setPadding(new Insets(10, 16, 10, 16));
        return bar;
    }

    private TestLaunchView newTestLaunchView() {
        return new TestLaunchView(user, runner -> {
            runner.setOnFinished(resultSummary -> {
                TestLaunchView launchView = newTestLaunchView();
                launchView.showResultSummary(resultSummary);
                setTestContent(launchView);
                tabs.getTabs().set(2, new Tab("История", scrollable(new HistoryView())));
                tabs.getTabs().get(2).setClosable(false);
                tabs.getSelectionModel().select(testTab);
                setTop(workplaceToolbar);
                setCenter(tabs);
            });
            setTestContent(runner);
            setTop(null);
            setCenter(scrollable(runner));
        });
    }

    private void setTestContent(Node content) {
        testTab.setContent(scrollable(content));
    }

    private ScrollPane scrollable(Node content) {
        ScrollPane scrollPane = new ScrollPane(content);
        scrollPane.setFitToWidth(true);
        scrollPane.setPannable(!(content instanceof TestRunnerView));
        scrollPane.setHbarPolicy(ScrollPane.ScrollBarPolicy.AS_NEEDED);
        scrollPane.setVbarPolicy(ScrollPane.ScrollBarPolicy.AS_NEEDED);
        return scrollPane;
    }
}
