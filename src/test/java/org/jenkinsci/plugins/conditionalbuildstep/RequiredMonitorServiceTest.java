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

        StubBuilder(BuildStepMonitor monitor) {
            this.monitor = monitor;
        }

        @Override
        public BuildStepMonitor getRequiredMonitorService() {
            return monitor;
        }

        @Override
        public boolean perform(AbstractBuild<?, ?> build, Launcher launcher, BuildListener listener)
                throws IOException, InterruptedException {
            return true;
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
}
