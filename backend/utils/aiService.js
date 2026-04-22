import dotenv from "dotenv";
dotenv.config();
import OpenAI from "openai";
const client = new OpenAI({
  apiKey: process.env.OPENROUTER_API_KEY,
  baseURL: "https://openrouter.ai/api/v1"
});

export const analyzeDocument = async (text) => {
  try {
    const response = await client.chat.completions.create({
      model: "openrouter/free",
      messages: [
        {
          role: "user",
          content: `
You are an AI that analyzes OCR text from documents.
You are a strict document verification AI.

ONLY use the given OCR text.
DO NOT guess or invent information.

Return STRICT JSON ONLY:

{
  "document_type": "",
  "summary": "",
  "issues": []
}

Allowed document types:
- ID Card
- Library Receipt
- Lab Clearance
- Internship Certificate
- Bonafide Certificate
- Fee Receipt
- Unknown

Rules:
- If text is empty → "no readable text"
- If text is unclear → "low OCR quality"
- NEVER generate fake names or numbers

🔴 IMPORTANT:
For summary:
- Extract key fields from text (name, id, department, dates, etc.)
- Write a structured summary
- DO NOT keep it generic

Examples:
- "ID card of John Doe, Computer Engineering, ID: 12345"
- "Library receipt for student ABC with pending dues"
- "Internship certificate for XYZ from Jan 2025 to Mar 2025"

OCR TEXT:
${text}
`
        }
      ]
    });

    const resultText = response.choices[0].message.content;

    // 🔥 CLEAN MARKDOWN
    const cleaned = resultText
      .replace(/```json/g, "")
      .replace(/```/g, "")
      .trim();

    try {
      return JSON.parse(cleaned);
    } catch {
      return {
        document_type: "unknown",
        summary: cleaned,
        issues: ["AI format issue"]
      };
    }

  } catch (error) {
    console.log("AI Error:", error.message);

    return {
      document_type: "error",
      summary: "AI failed",
      issues: []
    };
  }
};