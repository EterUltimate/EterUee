import * as React from "react";
import { Bot, Eye, Square } from "lucide-react";
import { toast } from "sonner";

import { Button } from "~/components/ui/button";
import { Dialog, DialogContent, DialogDescription, DialogHeader, DialogTitle } from "~/components/ui/dialog";
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from "~/components/ui/select";
import { roleplayApi } from "~/services/roleplay";
import type { CompletionMode, ReasoningLevel, GenerateRoleplayRequest, RoleplayPreview, RoleplaySummary } from "~/types/roleplay";

type Mode = "Sources" | "Fields" | "Changes";

function flatten(value: unknown, path = "", fields = new Map<string, string>()) {
  if (typeof value === "object" && value !== null) {
    for (const [key, child] of Object.entries(value)) {
      const field = Array.isArray(value) ? `${path}[${key}]` : path ? `${path}.${key}` : key;
      flatten(child, field, fields);
    }
  } else {
    fields.set(path, typeof value === "string" ? value : JSON.stringify(value));
  }
  return fields;
}

function rows(mode: Mode, preview: RoleplayPreview, last: RoleplayPreview | null) {
  const result: Array<[string, string]> = [];
  if (mode === "Sources") {
    result.push(["Model", preview.payload.model]);
    preview.payload.messages.forEach((message, index) => {
      const details = message.parts.map((part) => part.text ?? part.reasoning ?? JSON.stringify(part, null, 2));
      result.push([`${message.role} · ${preview.sources[index]}`, details.join("\n")]);
    });
    for (const tool of preview.payload.tools) {
      result.push([`Tool · ${preview.toolSources[tool.name]}`, `${tool.name}\n${tool.description}`]);
    }
    return result;
  }
  const next = flatten(preview.payload);
  if (mode === "Fields" || !last) return [...next];
  const previous = flatten(last.payload);
  for (const field of new Set([...previous.keys(), ...next.keys()])) {
    const before = previous.get(field);
    const after = next.get(field);
    if (before === after) continue;
    if (before !== undefined) result.push([`− ${field}`, before]);
    if (after !== undefined) result.push([`+ ${field}`, after]);
  }
  return result;
}

function Inspector({ preview, last, close }: {
  preview: RoleplayPreview;
  last: RoleplayPreview | null;
  close: () => void;
}) {
  const [mode, setMode] = React.useState<Mode>("Sources");
  const lines = React.useMemo(() => rows(mode, preview, last), [mode, preview, last]);
  return (
    <Dialog open onOpenChange={(open) => { if (!open) close(); }}>
      <DialogContent className="flex h-dvh w-full max-w-full flex-col gap-3 overflow-hidden rounded-none sm:h-[84dvh] sm:max-w-4xl sm:rounded-lg">
        <DialogHeader>
          <DialogTitle>Request preview</DialogTitle>
          <DialogDescription>
            This is the input to the AI SDK. Previewing does not send it to a model or change your chat.
          </DialogDescription>
        </DialogHeader>
        <div className="flex flex-wrap gap-2">
          {(["Sources", "Fields", "Changes"] as const).map((tab) => (
            <Button key={tab} variant={tab === mode ? "default" : "outline"} size="sm"
              disabled={tab === "Changes" && !last} onClick={() => setMode(tab)}>
              {tab}
            </Button>
          ))}
        </div>
        <div className="min-h-0 flex-1 space-y-4 overflow-auto" key={mode}>
          {lines.length === 0 ? <p>No changes since the last request.</p> : null}
          {lines.map(([label, value], index) => (
            <div key={index} className="space-y-1 [content-visibility:auto] [contain-intrinsic-size:auto_64px]">
              <h4 className="break-all text-xs font-semibold text-muted-foreground">{label}</h4>
              <pre className="whitespace-pre-wrap break-words text-sm">{value}</pre>
            </div>
          ))}
        </div>
      </DialogContent>
    </Dialog>
  );
}

export function RoleplayRequestControls({
  chatId, summary, request, onChange, onGenerate, generating, onStop, last,
}: {
  chatId: string;
  summary: RoleplaySummary | null;
  request: GenerateRoleplayRequest;
  onChange: (patch: Partial<GenerateRoleplayRequest>) => void;
  onGenerate: () => void;
  generating: boolean;
  onStop: () => void;
  last: RoleplayPreview | null;
}) {
  const [preview, setPreview] = React.useState<RoleplayPreview | null>(null);
  const [loading, setLoading] = React.useState(false);
  const worlds = request.worldInfoIds ?? [];
  const previewRequest = async () => {
    setLoading(true);
    try {
      setPreview(await roleplayApi.chats.preview(chatId, request));
    } catch (error) {
      toast.error(error instanceof Error ? error.message : "Preview failed");
    } finally {
      setLoading(false);
    }
  };

  return (
    <>
      <Select value={request.completionMode ?? "CHAT"} disabled={generating}
        onValueChange={(value) => onChange({ completionMode: value as CompletionMode })}>
        <SelectTrigger className="h-8 w-48" aria-label="Completion API"><SelectValue /></SelectTrigger>
        <SelectContent>
          <SelectItem value="CHAT">Chat completion</SelectItem>
          <SelectItem value="GENERIC">Self-hosted · /v1/completions</SelectItem>
          <SelectItem value="OLLAMA">Self-hosted · Ollama</SelectItem>
          <SelectItem value="LLAMA_CPP">Self-hosted · llama.cpp</SelectItem>
          <SelectItem value="TABBY">Self-hosted · TabbyAPI</SelectItem>
          <SelectItem value="APHRODITE">Self-hosted · Aphrodite</SelectItem>
          <SelectItem value="HUGGINGFACE">Self-hosted · Hugging Face TGI</SelectItem>
        </SelectContent>
      </Select>
      {request.completionMode === "CHAT" ? (
        <Select value={request.reasoningLevel ?? "off"} disabled={generating}
          onValueChange={(value) => onChange({ reasoningLevel: value as ReasoningLevel })}>
          <SelectTrigger className="h-8 w-40" aria-label="Reasoning level"><SelectValue /></SelectTrigger>
          <SelectContent>
            {["off", "auto", "low", "medium", "high", "xhigh", "max"].map((effort) => (
              <SelectItem key={effort} value={effort}>Reasoning · {effort}</SelectItem>
            ))}
          </SelectContent>
        </Select>
      ) : null}
      <Select value={request.presetId || "none"} disabled={generating} onValueChange={(value) => {
        const preset = summary?.presets.find((item) => item.id === value);
        const params = preset?.parameters;
        const patch: Partial<GenerateRoleplayRequest> = { presetId: preset?.id ?? "" };
        const temperature = Number(params?.temperature);
        const tokens = Number(params?.openai_max_tokens ?? params?.max_tokens);
        if (temperature >= 0 && temperature <= 2) patch.temperature = temperature;
        if (Number.isInteger(tokens) && tokens > 0 && tokens <= 131072) patch.maxTokens = tokens;
        onChange(patch);
      }}>
        <SelectTrigger className="h-8 w-44" aria-label="Prompt preset"><SelectValue /></SelectTrigger>
        <SelectContent>
          <SelectItem value="none">No preset</SelectItem>
          {summary?.presets.map((preset) => <SelectItem key={preset.id} value={preset.id}>{preset.name}</SelectItem>)}
        </SelectContent>
      </Select>
      {summary?.worldInfos.length ? (
        <details className="relative">
          <summary className="cursor-pointer rounded-md border px-3 py-1.5 text-sm">World info ({worlds.length})</summary>
          <div className="absolute right-0 z-10 mt-1 max-h-56 w-56 space-y-1 overflow-auto rounded-md border bg-popover p-2 shadow-md">
            {summary.worldInfos.map((world) => (
              <label key={world.id} className="flex items-center gap-2 p-1 text-sm">
                <input type="checkbox" disabled={generating} checked={worlds.includes(world.id)}
                  onChange={(event) => onChange({
                    worldInfoIds: event.target.checked ? [...worlds, world.id] : worlds.filter((id) => id !== world.id),
                  })} />
                <span className="break-words">{world.name}</span>
              </label>
            ))}
          </div>
        </details>
      ) : null}
      <Button variant="outline" size="sm" onClick={() => void previewRequest()} disabled={loading || generating}>
        <Eye className="size-4" />{loading ? "Preparing…" : "Preview"}
      </Button>
      {generating ? (
        <Button variant="outline" size="sm" onClick={onStop}><Square className="size-4" />Stop</Button>
      ) : (
        <Button size="sm" onClick={onGenerate} disabled={loading}>
          <Bot className="size-4" />{request.userMessage ? "Send & generate" : "Generate"}
        </Button>
      )}
      {preview ? <Inspector preview={preview} last={last} close={() => setPreview(null)} /> : null}
    </>
  );
}
