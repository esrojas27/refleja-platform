import type { NextConfig } from "next";

const nextConfig: NextConfig = {
  output: "standalone",
  async redirects() {
    return [{
      source: "/organizations/:org/programs/:program/enrollments/:participant/progress",
      destination: "/organizations/:org/programs/:program/enrollments?participante=:participant",
      permanent: false,
    }];
  },
};

export default nextConfig;
