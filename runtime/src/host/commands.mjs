// App-owned commands: the skills (prompt expansions, one per invoking turn) and the templates
// (prompt text inserted into the composer). The documents are re-read from the workspace on
// request, so a skill added after startup is expandable on its next invocation.

import { SKILL_KIND, commandRows, discoverCommands } from '../commands.mjs';

export function createCommandSurface({ bridge, requireOpen, workspaceRoot }) {
  let skills = [];

  /**
   * Re-read the app-owned command documents and re-publish the pickers' rows.
   *
   * A skill is expanded into its invoking turn's prompt (`skills.mjs`), so discovery only has to
   * keep the parsed documents; templates are returned as text to insert. The rows carry everything
   * the pickers render — the catalog is never truncated here, because a viewport's height is not a
   * discovery limit.
   */
  async function commands(query = {}) {
    requireOpen();
    const discovered = await discoverCommands(bridge.call, workspaceRoot());
    skills = discovered.commands.filter(command => command.kind === SKILL_KIND);
    const value = {
      rows: commandRows(discovered.commands),
      dirs: discovered.dirs,
      errors: discovered.errors,
      ...(typeof query?.kind === 'string' && query.kind ? { kind: query.kind } : {}),
    };
    bridge.emit({ type: 'commands', value });
    return value;
  }

  return { commands, skills: () => skills };
}
