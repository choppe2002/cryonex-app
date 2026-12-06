FROM python:3.12-slim

RUN apt-get update && apt-get install -y --no-install-recommends ca-certificates && rm -rf /var/lib/apt/lists/*

WORKDIR /app
COPY server.py admin.html /app/

ENV CRYONEX_HOST=0.0.0.0
ENV PORT=8787
ENV CRYONEX_DB_PATH=/data/cryonex.db

RUN mkdir -p /data
EXPOSE 8787

CMD ["python", "-u", "server.py"]
