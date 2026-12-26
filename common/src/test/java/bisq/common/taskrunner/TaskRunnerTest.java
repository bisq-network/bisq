/*
 * This file is part of Bisq.
 *
 * Bisq is free software: you can redistribute it and/or modify it
 * under the terms of the GNU Affero General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or (at
 * your option) any later version.
 *
 * Bisq is distributed in the hope that it will be useful, but WITHOUT
 * ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or
 * FITNESS FOR A PARTICULAR PURPOSE. See the GNU Affero General Public
 * License for more details.
 *
 * You should have received a copy of the GNU Affero General Public License
 * along with Bisq. If not, see <http://www.gnu.org/licenses/>.
 */

package bisq.common.taskrunner;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class TaskRunnerTest {
    private final TestModel model = new TestModel();
    private final TaskRunner<TestModel> taskRunner = new TaskRunner<>(model,
            () -> model.events.add("result"),
            errorMessage -> model.events.add("error"));

    @Test
    void aCancelReachesTheTaskWhichIsStillOpen() {
        taskRunner.addTasks(CompletingTask.class, WaitingTask.class, CompletingTask.class);
        taskRunner.run();
        assertEquals(List.of("run CompletingTask", "run WaitingTask"), model.events);
        model.events.clear();

        taskRunner.cancel();
        assertEquals(List.of("cancel WaitingTask"), model.events);

        model.waitingTask.complete();
        assertEquals(List.of("cancel WaitingTask"), model.events);
    }

    @Test
    void aCancelBeforeTheRunKeepsTheTasksFromRunning() {
        taskRunner.addTasks(WaitingTask.class);

        taskRunner.cancel();
        taskRunner.run();

        assertEquals(List.of(), model.events);
    }

    private static class TestModel implements Model {
        private final List<String> events = new ArrayList<>();
        private WaitingTask waitingTask;

        @Override
        public void onComplete() {
        }
    }

    private abstract static class TestTask extends Task<TestModel> {
        TestTask(TaskRunner<TestModel> taskRunner, TestModel model) {
            super(taskRunner, model);
        }

        @Override
        protected void run() {
            model.events.add("run " + getClass().getSimpleName());
        }

        @Override
        protected void onCanceled() {
            model.events.add("cancel " + getClass().getSimpleName());
        }
    }

    private static class CompletingTask extends TestTask {
        CompletingTask(TaskRunner<TestModel> taskRunner, TestModel model) {
            super(taskRunner, model);
        }

        @Override
        protected void run() {
            super.run();
            complete();
        }
    }

    private static class WaitingTask extends TestTask {
        WaitingTask(TaskRunner<TestModel> taskRunner, TestModel model) {
            super(taskRunner, model);
            model.waitingTask = this;
        }
    }
}
