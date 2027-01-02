# Research notes
[Netflix TechBlog on Druid](https://netflixtechblog.com/stop-answering-the-same-question-twice-interval-aware-caching-for-druid-at-netflix-scale-22fadc9b840e) describes factoring time out of a query signature, reusing time segments and preserving known empty intervals. Age-dependent freshness reflects ingestion delay. Here the dataset is a snapshot, buckets are equal UTC hours, expiration is fixed and a managed change invalidates the entire store. The replay exposes a cost of fragmentation by recording the number of gap reads separately from reused hours.

[Song et al., NSDI 2020](https://www.usenix.org/conference/nsdi20/presentation/song) study CDN replacement through a relaxed future-access boundary. Their [paper](https://www.usenix.org/system/files/nsdi20-paper-song.pdf) motivated asking whether bounded prediction can guide eviction. CHRONOS uses fixed-horizon logistic classification and ranks a small recency-ordered candidate set by estimated work per byte. It does not implement their boundary estimator, CDN trace evaluation or training system.

The experiment here combines a deterministic interval planner with independent retention policies. No affiliation, production equivalence, scientific novelty or industrial scale is claimed.

## Related work screening
[Li et al. (2010)](https://arxiv.org/abs/1003.0146) motivate conditioning an action on observed context. The tabular experiment here uses four context bins and bounded periodic exploration. It does not implement LinUCB or establish a regret bound.

[Amazon Redset](https://github.com/amazon-science/redset) provides sampled Redshift workload metadata under CC BY-NC 4.0. Query shape and arrival metadata could motivate a separate noncommercial timing study. They do not identify CHRONOS UTC bucket reuse. [ClickBench](https://github.com/ClickHouse/ClickBench) is a broader analytical database workload with different schemas and queries. We did not establish a compatible dataset redistribution license and exact semantic mapping for this archive. Neither dataset was downloaded or used to claim external validity.
