package org.jenkinsci.plugins.conditionalbuildstep;

import hudson.Launcher;
import hudson.model.AbstractBuild;
import hudson.model.BuildListener;
import hudson.tasks.BuildStep;
import hudson.tasks.BuildStepMonitor;
import hudson.tasks.Builder;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Wrapped steps must run through their own {@link BuildStepMonitor} inside
 * {@link BuilderChain}, the way Jenkins core runs top-level steps. The
 * container itself keeps the default {@code NONE} monitor so that core does
 * not block concurrent builds before the run condition is evaluated.
 */
class RequiredMonitorServiceTest {

    private static class StubBuilder extends Builder {
        private final BuildStepMonitor monitor;
        private final boolean result;
        private final List<String> executions;
        private final String name;

        StubBuilder(BuildStepMonitor monitor) {
            this(monitor, true, null, null);
        }

        StubBuilder(BuildStepMonitor monitor, boolean result, List<String> executions, String name) {
            this.monitor = monitor;
            this.result = result;
            this.executions = executions;
            this.name = name;
        }

        @Override
        public BuildStepMonitor getRequiredMonitorService() {
            return monitor;
        }

        @Override
        public boolean perform(AbstractBuild<?, ?> build, Launcher launcher, BuildListener listener)
                throws IOException, InterruptedException {
            if (executions != null) {
                executions.add(name);
            }
            return result;
        }
    }

    @Test
    void containerKeepsNoneMonitorSoConditionIsEvaluatedFirst() {
        ConditionalBuilder builder = new ConditionalBuilder(null, null, Arrays.<BuildStep>asList(
                new StubBuilder(BuildStepMonitor.BUILD),
                new StubBuilder(BuildStepMonitor.STEP)));
        assertEquals(BuildStepMonitor.NONE, builder.getRequiredMonitorService());
        assertEquals(BuildStepMonitor.NONE,
                new BuilderChain(Collections.<BuildStep>emptyList()).getRequiredMonitorService());
        // Even populated with STEP/BUILD children, the chain itself must
        // report NONE; synchronization happens per child inside perform.
        assertEquals(BuildStepMonitor.NONE,
                new BuilderChain(Arrays.<BuildStep>asList(
                        new StubBuilder(BuildStepMonitor.STEP),
                        new StubBuilder(BuildStepMonitor.BUILD))).getRequiredMonitorService());
    }

    @Test
    void builderChainRunsStepsInOrderAndStopsOnFailure() throws Exception {
        List<String> executions = new ArrayList<>();
        BuilderChain chain = new BuilderChain(Arrays.<BuildStep>asList(
                new StubBuilder(BuildStepMonitor.NONE, true, executions, "first"),
                new StubBuilder(BuildStepMonitor.NONE, false, executions, "second"),
                new StubBuilder(BuildStepMonitor.NONE, true, executions, "third")));
        assertFalse(chain.perform((AbstractBuild<?, ?>) null, null, null));
        assertEquals(Arrays.asList("first", "second"), executions);
    }

    @Test
    void builderChainRunsAllStepsWhenAllSucceed() throws Exception {
        List<String> executions = new ArrayList<>();
        BuilderChain chain = new BuilderChain(Arrays.<BuildStep>asList(
                new StubBuilder(BuildStepMonitor.NONE, true, executions, "first"),
                new StubBuilder(BuildStepMonitor.NONE, true, executions, "second")));
        assertTrue(chain.perform((AbstractBuild<?, ?>) null, null, null));
        assertEquals(Arrays.asList("first", "second"), executions);
    }
}
