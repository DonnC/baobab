/**
 * Extension points of the Baobab assistant.
 *
 * <ul>
 *   <li>{@link com.baobab.core.ai.BaobabAi}: the workspace's model for an app's own features, as Spring AI's
 *       {@code ChatClient}.</li>
 *   <li>{@link com.baobab.core.ai.BaobabAiTools}: a bean whose Spring AI {@code @Tool} methods the assistant may
 *       use. {@link com.baobab.core.ai.BaobabAiTool} is the interface for a tool that words its own question or is
 *       offered only to some users.</li>
 *   <li>{@link com.baobab.core.ai.BaobabAiProvider}: turns the settings in AI Settings into a Spring AI
 *       {@code ChatModel}. Baobab ships Anthropic and OpenAI-compatible providers; an app adds another as a bean.</li>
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
