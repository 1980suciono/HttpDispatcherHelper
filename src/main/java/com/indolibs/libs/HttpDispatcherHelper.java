package com.indolibs.libs;

import com.indolibs.libs.JobDispatcher;
import com.indolibs.libs.HttpHandler2.HttpBytesLoader;
import com.indolibs.libs.HttpHandler2.HttpDataLoader;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

public class HttpDispatcherHelper {

    public interface OnItemComplete<T, R> {
        void onComplete(int index, Thread loader, Content<T> content, R result);
    }

    public interface OnBatchComplete<T, R> {
        void onAllComplete(List<Content<T>> contents, List<R> results);
    }

    public static class LoaderJob<T, R> {
        public final Content<T> content;
        public final Thread loader;
        private final AtomicReference<byte[]> outputRef;
		
		private LoaderJob(Content<T> content, Thread loader,AtomicReference<byte[]> outputRef) {
			this.content = content;
			this.loader = loader;
			this.outputRef = outputRef;
		}
		
		public static <T> LoaderJob<T, String> forText(
				HttpHandler2 handler,
				Content<T> content,
				String url,
				String[] headers,
				String[] dataPosting,
				String method) {
			HttpDataLoader<T> dataLoader = handler.new HttpDataLoader<>(handler, url, headers, dataPosting, method);
			return new LoaderJob<>(content, dataLoader,null);
		}

		public static <T> LoaderJob<T, byte[]> forBytes(
				HttpHandler2 handler,
				Content<T> content,
				String url,
				String[] headers,
				String[] dataPosting,
				String method) {
			final AtomicReference<byte[]> bytesRef = new AtomicReference<>();
			HttpBytesLoader bytesLoader = handler.new HttpBytesLoader(handler, url, headers, dataPosting, method) {
				@Override
				public void setBytes(byte[] bytes) {
					super.setBytes(bytes);
					bytesRef.set(bytes);
				}
			};
			return new LoaderJob<>(content, bytesLoader,bytesRef);
		}

        @SuppressWarnings("unchecked")
        R resolveResult() {
            if (loader instanceof HttpDataLoader) {
                try {
                    if (content != null && content.getStrObj() != null) {
						content.message(String.valueOf(content.getStrObj()));
                        return (R) String.valueOf(content.getStrObj());
                    }
                } catch (Exception e) {
                    if (content != null) {
                        content.state("{state : failed, message : " + e.getMessage() + "}");
                    }
                }			
                return null;
            }else if (loader instanceof HttpBytesLoader){
				return (R) outputRef.get();
			}
			return null;
        }
    }

    private final JobDispatcher jobDispatcher;
	
	public void clearJobQueue() {
		jobDispatcher.clearTaskQueue();
	}

    public HttpDispatcherHelper(int maxJobs) {
        this.jobDispatcher = new JobDispatcher(maxJobs);
    }

    public HttpDispatcherHelper(JobDispatcher jobDispatcher) {
        if (jobDispatcher == null) {
            throw new IllegalArgumentException("jobDispatcher must not be null");
        }
        this.jobDispatcher = jobDispatcher;
    }

    public <T, R> void dispatch(
            List<LoaderJob<T, R>> jobs,
            OnItemComplete<T, R> onItemComplete,
            OnBatchComplete<T, R> onAllComplete) {
        if (jobs == null || jobs.isEmpty()) {
            if (onAllComplete != null) {
                onAllComplete.onAllComplete(Collections.emptyList(), Collections.emptyList());
            }
            return;
        }

        final int total = jobs.size();
        final AtomicInteger completedCount = new AtomicInteger(0);
        final List<Content<T>> collectedContents = Collections.synchronizedList(new ArrayList<>(total));
        final List<R> collectedResults = Collections.synchronizedList(new ArrayList<>(Collections.nCopies(total, null)));

        for (LoaderJob<T, R> job : jobs) {
            collectedContents.add(job.content);
        }

        for (int i = 0; i < total; i++) {
            final int index = i;
            final LoaderJob<T, R> job = jobs.get(i);

            jobDispatcher.submit(() -> {
                job.loader.run();
                R result = job.resolveResult();
                collectedResults.set(index, result);

                if (onItemComplete != null) {
                    onItemComplete.onComplete(index, job.loader, job.content, result);
                }

                if (completedCount.incrementAndGet() == total && onAllComplete != null) {
                    onAllComplete.onAllComplete(collectedContents, collectedResults);
                }
            });
        }
    }
}