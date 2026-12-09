/**
 * Extension points of the Baobab assistant.
 *
 * <ul>
 *   <li>{@link com.baobab.core.ai.BaobabAiProvider}: talks to one model API. Baobab ships Anthropic and
 *       OpenAI-compatible providers; an app adds another by registering a Spring bean.</li>
 *   <li>{@link com.baobab.core.ai.BaobabAiTool}: something the assistant can do. Built-in tools read knowledge,
 *       metadata and records; an app adds its own tools as Spring beans and they are offered automatically.</li>
 * </ul>
 *
 * <p>The assistant always acts as the signed-in user. A tool that touches data declares an
 * {@link com.baobab.core.ai.BaobabAiApproval}, and the server runs it only after the user allows that exact call.</p>
 *
 * <p>Knowledge is markdown on the classpath under {@code baobab/knowledge/}. Baobab's skills and docs and the
 * vant-flow skill are packaged there at build time; an app adds its own by placing {@code .md} files under
 * {@code src/main/resources/baobab/knowledge/<app-id>/}. Each file's front matter {@code name} and
 * {@code description} go into the index the model sees on every question.</p>
 */
package com.baobab.core.ai;
