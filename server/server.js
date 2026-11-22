require('dotenv').config();
const http = require('http');

const PORT = process.env.PORT || 8080;
const GEMINI_API_KEY = process.env.GEMINI_API_KEY;

// Simple in-memory rate limiting map: IP -> last request timestamp
const rateLimitMap = new Map();
const RATE_LIMIT_WINDOW_MS = 3000; // Minimum 3 seconds between requests per IP

// Cache for available models fetched from Gemini API ListModels
let cachedAvailableModels = [];
let defaultSelectedModel = 'gemini-1.5-flash';

/**
 * Fetches available models from Gemini API using ListModels and selects a suitable flash model.
 */
async function fetchAndCacheAvailableModels() {
    if (!GEMINI_API_KEY) {
        console.warn('⚠️ GEMINI_API_KEY is not set. Skipping ListModels fetch.');
        return;
    }

    try {
        const url = `https://generativelanguage.googleapis.com/v1beta/models?key=${GEMINI_API_KEY}`;
        const response = await fetch(url);
        if (!response.ok) {
            console.error(`Failed to fetch models (HTTP ${response.status})`);
            return;
        }

        const data = await response.json();
        if (data.models && Array.isArray(data.models)) {
            // Filter models that support generateContent and prioritize flash models
            cachedAvailableModels = data.models
                .filter(m => m.supportedGenerationMethods && m.supportedGenerationMethods.includes('generateContent'))
                .map(m => m.name.replace('models/', ''));

            console.log('📌 Supported models for generateContent:', cachedAvailableModels);

            // Select preferred lightweight flash model
            const preferredFlash = cachedAvailableModels.find(m => m.includes('2.0-flash') || m.includes('1.5-flash'));
            if (preferredFlash) {
                defaultSelectedModel = preferredFlash;
                console.log(`✨ Automatically selected active flash model: ${defaultSelectedModel}`);
            } else if (cachedAvailableModels.length > 0) {
                defaultSelectedModel = cachedAvailableModels[0];
                console.log(`✨ Selected fallback available model: ${defaultSelectedModel}`);
            }
        }
    } catch (err) {
        console.error('Error fetching available models:', err.message);
    }
}

const server = http.createServer(async (req, res) => {
    // CORS headers for flexibility with ngrok / local testing
    res.setHeader('Access-Control-Allow-Origin', '*');
    res.setHeader('Access-Control-Allow-Methods', 'POST, OPTIONS');
    res.setHeader('Access-Control-Allow-Headers', 'Content-Type');

    if (req.method === 'OPTIONS') {
        res.writeHead(204);
        res.end();
        return;
    }

    if (req.method === 'POST' && req.url === '/api/ai/generate') {
        // 1. Rate Limiting Check
        const clientIp = req.socket.remoteAddress || 'unknown';
        const now = Date.now();
        const lastRequestTime = rateLimitMap.get(clientIp) || 0;
        if (now - lastRequestTime < RATE_LIMIT_WINDOW_MS) {
            res.writeHead(429, { 'Content-Type': 'application/json; charset=utf-8' });
            res.end(JSON.stringify({ error: 'Rate limit exceeded. Please wait a few seconds before trying again.' }));
            return;
        }
        rateLimitMap.set(clientIp, now);

        // 2. Read Request Body
        let body = '';
        req.on('data', chunk => {
            body += chunk.toString();
            if (body.length > 1024 * 64) { // 64KB payload limit
                res.writeHead(413, { 'Content-Type': 'application/json; charset=utf-8' });
                res.end(JSON.stringify({ error: 'Payload too large' }));
                req.destroy();
            }
        });

        req.on('end', async () => {
            try {
                if (!body) {
                    res.writeHead(400, { 'Content-Type': 'application/json; charset=utf-8' });
                    res.end(JSON.stringify({ error: 'Missing request body' }));
                    return;
                }

                const jsonBody = JSON.parse(body);
                const { prompt, modelName } = jsonBody;

                // 3. Request Validation
                if (!prompt || typeof prompt !== 'string' || prompt.trim().length === 0) {
                    res.writeHead(400, { 'Content-Type': 'application/json; charset=utf-8' });
                    res.end(JSON.stringify({ error: 'Invalid or missing "prompt" field' }));
                    return;
                }

                // Check if API key is configured
                if (!GEMINI_API_KEY) {
                    res.writeHead(500, { 'Content-Type': 'application/json; charset=utf-8' });
                    res.end(JSON.stringify({ error: 'Server configuration error: GEMINI_API_KEY is not set' }));
                    return;
                }

                // 4. Build Model Retry Queue (Fallback across alternative available flash models)
                let modelQueue = [];
                if (cachedAvailableModels.length > 0) {
                    // Prioritize requested or default model first, then other available flash/gemini models
                    const primaryModel = (modelName && cachedAvailableModels.includes(modelName)) ? modelName : defaultSelectedModel;
                    modelQueue.push(primaryModel);

                    // Add other available flash models as fallback candidates
                    cachedAvailableModels.forEach(m => {
                        if (m !== primaryModel && !modelQueue.includes(m)) {
                            modelQueue.push(m);
                        }
                    });
                } else {
                    modelQueue = [modelName || defaultSelectedModel, 'gemini-1.5-flash', 'gemini-2.0-flash'];
                }

                let lastErrorResponse = null;
                let generatedText = null;

                // 5. Try calling Gemini API with automatic model fallback / retry on 503 / high demand
                for (let i = 0; i < Math.min(modelQueue.length, 3); i++) {
                    const apiModelName = modelQueue[i];
                    console.log(`🚀 Executing Gemini request [Model: ${apiModelName}] (Attempt ${i + 1}/${Math.min(modelQueue.length, 3)})`);

                    try {
                        const geminiUrl = `https://generativelanguage.googleapis.com/v1beta/models/${apiModelName}:generateContent?key=${GEMINI_API_KEY}`;

                        const controller = new AbortController();
                        const timeoutId = setTimeout(() => controller.abort(), 20000); // 20s timeout per attempt

                        const geminiResponse = await fetch(geminiUrl, {
                            method: 'POST',
                            headers: { 'Content-Type': 'application/json' },
                            body: JSON.stringify({
                                contents: [
                                    {
                                        parts: [
                                            { text: prompt }
                                        ]
                                    }
                                ]
                            }),
                            signal: controller.signal
                        });

                        clearTimeout(timeoutId);

                        if (geminiResponse.ok) {
                            const geminiData = await geminiResponse.json();
                            generatedText = geminiData.candidates?.[0]?.content?.parts?.[0]?.text;
                            if (generatedText) {
                                console.log(`✅ Success with model: ${apiModelName}`);
                                break; // Success!
                            }
                        } else {
                            const errorText = await geminiResponse.text();
                            let errorDetails = errorText;
                            try {
                                const errJson = JSON.parse(errorText);
                                errorDetails = errJson.error?.message || errorText;
                            } catch (_) {}

                            console.warn(`⚠️ Model ${apiModelName} failed (HTTP ${geminiResponse.status}): ${errorDetails}`);
                            lastErrorResponse = { status: geminiResponse.status, error: errorDetails };

                            // If overloaded (503) or rate-limited (429), retry with next model in queue
                            if (geminiResponse.status === 503 || geminiResponse.status === 429 || geminiResponse.status >= 500) {
                                continue;
                            } else {
                                // For client errors (e.g. 400 Bad Request), stop trying other models
                                break;
                            }
                        }
                    } catch (err) {
                        console.warn(`⚠️ Attempt with model ${apiModelName} threw error: ${err.message}`);
                        lastErrorResponse = { status: 500, error: err.message };
                        // Continue to next model on network/timeout errors
                    }
                }

                if (!generatedText) {
                    const status = lastErrorResponse?.status || 502;
                    const errMessage = lastErrorResponse?.error || 'All fallback models failed or returned empty response';
                    res.writeHead(status, { 'Content-Type': 'application/json; charset=utf-8' });
                    res.end(JSON.stringify({ error: `Gemini API error: ${errMessage}` }));
                    return;
                }

                // 6. Return expected format: {"text": "..."}
                res.writeHead(200, { 'Content-Type': 'application/json; charset=utf-8' });
                res.end(JSON.stringify({ text: generatedText }));

            } catch (err) {
                res.writeHead(500, { 'Content-Type': 'application/json; charset=utf-8' });
                res.end(JSON.stringify({ error: `Internal Server Error: ${err.message}` }));
            }
        });

    } else {
        res.writeHead(404, { 'Content-Type': 'application/json; charset=utf-8'});
        res.end(JSON.stringify({ error: 'Not Found' }));
    }
});

server.listen(PORT, '0.0.0.0', async () => {
    console.log(`FocusTrace AI Proxy Server running on http://0.0.0.0:${PORT}`);
    // Fetch available models on startup
    await fetchAndCacheAvailableModels();
});
