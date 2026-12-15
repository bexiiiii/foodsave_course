FROM python:3.12-slim
RUN pip install --no-cache-dir psycopg2-binary==2.9.9 \
 && useradd --system --uid 10001 legacysync
WORKDIR /app
COPY foodsave_sync.py /app/foodsave_sync.py
USER legacysync
ENV PYTHONUNBUFFERED=1
ENTRYPOINT ["python", "/app/foodsave_sync.py"]
