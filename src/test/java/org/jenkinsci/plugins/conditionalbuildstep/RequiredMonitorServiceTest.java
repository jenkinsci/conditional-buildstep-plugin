package org.jenkinsci.plugins.conditionalbuildstep;

import hudson.Launcher;
import hudson.model.AbstractBuild;
import hudson.model.BuildListener;
import hudson.tasks.BuildStep;
import hudson.tasks.BuildStepMonitor;
import hudson.tasks.Builder;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link ConditionalBuilder} (multiple steps) must expose the strongest
 * {@link BuildStepMonitor} required by its wrapped steps, matching what
 * {@code SingleConditionalBuilder} already does for its single step.
 * Otherwise Jenkins runs wrapped steps in parallel builds even when a
 * wrapped step asked for synchronization.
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

    private static ConditionalBuilder conditionalBuilder(BuildStep... steps) {
        List<BuildStep> builders = Arrays.asList(steps);
        return new ConditionalBuilder(null, null, builders);
    }

    @Test
    void noWrappedStepsRequiresNoMonitor() {
        assertEquals(BuildStepMonitor.NONE, conditionalBuilder().getRequiredMonitorService());
        assertEquals(BuildStepMonitor.NONE,
                new BuilderChain(Collections.emptyList()).getRequiredMonitorService());
    }

    @Test
    void wrappedStepsWithoutMonitorRequirementStayNone() {
        ConditionalBuilder builder = conditionalBuilder(
                new StubBuilder(BuildStepMonitor.NONE),
                new StubBuilder(BuildStepMonitor.NONE));
        assertEquals(BuildStepMonitor.NONE, builder.getRequiredMonitorService());
    }

    @Test
    void stepMonitorIsPropagated() {
        ConditionalBuilder builder = conditionalBuilder(
                new StubBuilder(BuildStepMonitor.NONE),
                new StubBuilder(BuildStepMonitor.STEP));
        assertEquals(BuildStepMonitor.STEP, builder.getRequiredMonitorService());
    }

    @Test
    void buildMonitorWinsOverStepMonitor() {
        ConditionalBuilder builder = conditionalBuilder(
                new StubBuilder(BuildStepMonitor.STEP),
                new StubBuilder(BuildStepMonitor.BUILD),
                new StubBuilder(BuildStepMonitor.NONE));
        assertEquals(BuildStepMonitor.BUILD, builder.getRequiredMonitorService());
    }

    @Test
    void builderChainPropagatesStrongestMonitor() {
        BuilderChain chain = new BuilderChain(Arrays.<BuildStep>asList(
                new StubBuilder(BuildStepMonitor.NONE),
                new StubBuilder(BuildStepMonitor.STEP)));
        assertEquals(BuildStepMonitor.STEP, chain.getRequiredMonitorService());
    }

    @Test
    void builderChainRunsStepsInOrderAndStopsOnFailure() throws Exception {
        List<String> executions = new java.util.ArrayList<>();
        BuilderChain chain = new BuilderChain(Arrays.<BuildStep>asList(
                new StubBuilder(BuildStepMonitor.NONE, true, executions, "first"),
                new StubBuilder(BuildStepMonitor.NONE, false, executions, "second"),
                new StubBuilder(BuildStepMonitor.NONE, true, executions, "third")));
        assertFalse(chain.perform((AbstractBuild<?, ?>) null, null, null));
        assertEquals(Arrays.asList("first", "second"), executions);
    }

    @Test
    void builderChainRunsAllStepsWhenAllSucceed() throws Exception {
        List<String> executions = new java.util.ArrayList<>();
        BuilderChain chain = new BuilderChain(Arrays.<BuildStep>asList(
                new StubBuilder(BuildStepMonitor.NONE, true, executions, "first"),
                new StubBuilder(BuildStepMonitor.NONE, true, executions, "second")));
        assertTrue(chain.perform((AbstractBuild<?, ?>) null, null, null));
        assertEquals(Arrays.asList("first", "second"), executions);
    }
}
