"""Native app wiring only; independent projects use external_rpa_scaffold."""
from pathlib import Path
from baobab_cli.services.app_scaffold import write_text


def sdk_sources():
    packaged = Path(__file__).resolve().parents[1] / 'sdk/python/src/baobab_rpa'
    source = Path(__file__).resolve().parents[4] / 'sdk/python/rpa/src/baobab_rpa'
    selected = packaged if packaged.is_dir() else source
    if not (selected / 'worker.py').is_file():
        raise ValueError('This CLI distribution is missing its Python RPA SDK assets')
    return selected


def scaffold_rpa(root, package, slug, language):
    if language != 'java': raise ValueError('Only native Java bots belong in Baobab apps')
    destination = root / 'src/main/java' / package.replace('.', '/') / 'automation'
    write_text(destination / 'BotConfiguration.java', f'''package {package}.automation;

import com.baobab.core.automation.*;
import com.baobab.rpa.WorkflowIdentity;
import org.springframework.context.annotation.*;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import java.util.*;

@Configuration("{slug}Automation")
@ConditionalOnProperty(name="baobab.automation.enabled", havingValue="true")
public class BotConfiguration {{
    private final WorkflowIdentity identity = WorkflowIdentity.forApp(BotConfiguration.class);
    @Bean("{slug}Workflow") public AutomationDefinition workflow() {{
        return new AutomationDefinition(identity.name(), identity.version(), "run", Map.of(
            "run", new AutomationDefinition.Node(identity.step("run"), Map.of("DONE", "done"))), Set.of("done"));
    }}
    @Bean("{slug}Step") public AutomationStep step() {{ return new RunStep(identity); }}
}}
''')
    write_text(destination / 'RunStep.java', f'''package {package}.automation;

import com.baobab.core.automation.*;
import com.baobab.rpa.WorkflowIdentity;
import java.util.Map;

public final class RunStep implements AutomationStep {{
    private final WorkflowIdentity identity;
    public RunStep(WorkflowIdentity identity) {{ this.identity=identity; }}
    public String implementation() {{ return identity.step("run"); }}
    public StepResult execute(AutomationStepContext context) {{
        context.checkControl();
        return StepResult.completed("DONE", Map.of("operationKey", context.operationKey()));
    }}
}}
''')
