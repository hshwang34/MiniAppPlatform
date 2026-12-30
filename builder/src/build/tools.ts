import { z } from 'zod';
import type { HostTool, ToolReply } from '../agent/types.ts';
import { planTool, type Plan } from '../app/plan.ts';
import { NOTHING_OUTSIDE, usesLines, type Uses } from '../app/catalog.ts';
import { worldTools } from '../app/worlds.ts';
import type { AppCheck, Seen } from './app-check.ts';
import { fixing } from './explain.ts';
import type { RunOptions } from './options.ts';
import { refusalTools } from './refusals.ts';
import { line, type Report } from './report.ts';
import { TESTS_FIRST, type TestsFirst } from './tests-first.ts';

interface About {
  options: RunOptions;
  report: Report;
  uses: Uses;
  check: AppCheck;
  /** How often the agent may ask for a check of one part. */
  checks: number;
  first: TestsFirst | undefined;
  ownWidget: boolean;
  signal: AbortSignal;
  /** Ends the work of the agent, because what it said means that nothing is built. */
  stop: () => void;
}

/** What the agent can call while it makes an app, besides reading and writing its files. */
export function buildTools(about: About): HostTool[] {
  const { options, report, uses, first, ownWidget, stop } = about;
  return [
    ...(options.plan ? [] : [ownPlanTool(about)]),
    ...(first?.tools ?? []),
    // With a plan that the person has agreed to, these are the only ways to say that it promises too much.
    ...(options.plan
      ? refusalTools(
          () => options.plan!,
          uses,
          (plan) => {
            report.plan = plan;
            stop();
          },
        )
      : []),
    checkTool(about),
    ...(options.widget === false || ownWidget
      ? []
      : worldTools(options.worlds ?? [], (world) => {
          report.world = world;
        })),
  ];
}

/** For a request without a plan that somebody agreed to: the agent makes one before it writes a file. */
function ownPlanTool({ options, report, uses, stop }: About): HostTool {
  const asksFor = usesLines(uses).length
    ? `"access" in app.json asks for exactly this, with a reason each: ${JSON.stringify(uses)}`
    : `The app uses ${NOTHING_OUTSIDE}, so app.json has no "access".`;
  return planTool(
    `${asksFor} Write the app, then call check_app.`,
    (plan: Plan) => {
      report.plan = plan;
      if (plan.decision !== 'build') return stop();
      if (options.onPlan) return options.onPlan(plan);
      options.onProgress?.(plan.summary);
      for (const assumption of plan.assumptions) options.onProgress?.(`Assuming: ${assumption}`);
    },
    uses,
  );
}

function checkTool({ options, report, check, checks, first, signal }: About): HostTool {
  const no = (text: string): ToolReply => ({ isError: true, text });
  let checking = false;
  return {
    name: 'check_app',
    description: 'Checks, builds and tries out the app in your folder. Returns problems to fix, or screenshots.',
    input: z.strictObject({}),
    async run() {
      if (report.plan?.decision !== 'build') return no('Call submit_plan first.');
      if (first && !first.files) return no(TESTS_FIRST);
      if (checking) return no('A check is already running.');
      if (check.calls >= checks) return no('No checks are left. Finish now. The final check runs by itself.');
      check.calls++;
      checking = true;
      const from = Date.now();
      try {
        options.onProgress?.('Checking the app');
        const seen = await check.run(false);
        options.onProgress?.(seen.passed ? 'All checks passed' : fixing(seen.problems));
        return reply(seen);
      } catch (error) {
        // This goes to the AI service, and an error can name folders on this computer. The full text stays in the report.
        if (signal.aborted) return no('The run was stopped.');
        check.note({ final: false, passed: false, ran: [], problems: [String(error)], crashed: true }, from);
        return no('The check itself failed. This is not a problem in your app. Try once more, then stop.');
      } finally {
        checking = false;
      }
    },
  };
}

/** What the agent hears of a check. */
function reply({ passed, problems, repeated, shots }: Seen): ToolReply {
  const said = problems.map(line).join('\n');
  // The pictures of a result the agent has already seen would only be paid for again.
  if (repeated) {
    return {
      text: passed
        ? 'Nothing has changed since the last check, which passed. It was not run again. Stop now.'
        : `Nothing has changed since the last check, so it was not run again. Change the app first. These problems remain:\n${said}`,
      isError: !passed,
    };
  }
  return {
    text: passed ? 'All checks passed. Look at the screenshots, fix anything that looks wrong, then stop.' : said,
    images: shots.map((s) => s.png),
    isError: !passed,
  };
}
