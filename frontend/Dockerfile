FROM node:22-alpine

ENV NODE_ENV=production HOST=0.0.0.0 PORT=5173
WORKDIR /app
COPY --chown=node:node index.html styles.css app.js data.js location.js server.js package.json ./
USER node
EXPOSE 5173
CMD ["node", "server.js"]
