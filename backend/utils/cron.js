import cron from "node-cron";
import Application from "../models/Application.js";
import { sendEmail } from "./emailService.js";

// 🔥 RUN EVERY 1 MINUTE (for testing)
cron.schedule("* * * * *", async () => {
  console.log("⏳ Running cron job...");

  try {
    const twoDaysAgo = new Date(Date.now() - 2 * 24 * 60 * 60 * 1000);

    const staleApps = await Application.find({
      status: "pending",
    }).populate("studentId");

    console.log("Found pending apps:", staleApps.length);

    for (const app of staleApps) {
      await sendEmail(
        app.studentId.email,
        "Reminder: Application Pending",
        `Your application ${app._id} is still pending approval.`
      );
    }

  } catch (error) {
    console.log("Cron error:", error.message);
  }
});